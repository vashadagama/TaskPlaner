package app.ui;

import app.exception.DataAccessException;
import app.exception.ValidationException;
import app.model.ArrowRoute;
import app.model.ArrowRoutePoint;
import app.model.DependencyKind;
import app.model.Task;
import app.model.TaskDependency;
import app.model.TaskEntry;
import app.model.TaskPosition;
import app.model.TaskStatus;
import app.model.TaskTree;
import app.repository.ArrowRouteRepository;
import app.repository.LayoutRepository;
import app.repository.ManualLayoutRepository;
import app.service.GraphService;
import app.service.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * Бесконечный минималистичный холст жизни.
 *
 * <p>Задачи выстраиваются сверху вниз: «НАЧАЛО» — главный верхний узел, от него
 * идут ветки к задачам без предшественников, а зависимости соединяют середину низа
 * одной карточки с серединой верха следующей. При приближении карточка, занявшая
 * больше половины экрана, растворяется: её название остаётся у входящей стрелки,
 * а подзадачи раскрываются тонкой цепочкой. Из последней подзадачи выходит толстая
 * стрелка к следующей крупной задаче.</p>
 */
public class GraphCanvas extends JPanel {

    private static final Logger log = LoggerFactory.getLogger(GraphCanvas.class);

    private static final double CARD_W = 224.0;
    private static final double CARD_H = 60.0;
    private static final double START_W = 224.0;
    private static final double START_H = 60.0;
    private static final double GAP_X = 34.0;
    private static final double GAP_Y = 54.0;
    private static final double START_GAP = 54.0;
    private static final double TITLE_ZONE = 34.0;
    private static final double DESC_ZONE = 16.0;
    private static final double PORT_HIT_RADIUS = 12.0;
    private static final double MIN_LOCAL = 8.0;
    private static final double CHILD_SCALE = 6.0;
    private static final double EXPAND_STEP = CHILD_SCALE;
    private static final double CENTER_PICK_PX = 140.0;
    private static final double MIN_ZOOM = 0.28;
    private static final double MAX_ZOOM = 24.0 * Math.pow(CHILD_SCALE, 9);
    private static final double DEFAULT_ZOOM = 1.0;
    private static final long FALLBACK_TREE_ID = -1L;
    private static final int ARROW_HEAD = 12;
    // Размеры стрелок задаются в экранных пикселях и делятся на zoom:
    // при приближении стрелки не растут и не перекрывают мелкий вложенный контент.
    private static final double ARROW_THICK_PX = 2.8;
    private static final double ARROW_THIN_PX = 1.25;
    private static final double ARROW_THICK_HEAD_PX = 10.5;
    private static final double ARROW_THIN_HEAD_PX = 7.0;
    private static final double ARROW_CORNER_PX = 12.0;
    private static final double ARROW_PORT_SPACING = 18.0;
    private static final double ARROW_STUB_PX = 18.0;
    private static final double ARROW_SIDE_MARGIN_PX = 14.0;
    private static final double ARROW_ENDPOINT_HIT_PX = 15.0;
    private static final double ARROW_LINE_HIT_PX = 7.0;
    private static final double ARROW_OBSTACLE_PAD_PX = 4.0;
    private static final double ROUTE_EPS = 1e-4;
    private static final double DRAG_THRESHOLD_PX = 4.0;
    private static final double EXIT_DROP_ZONE_PX = 72.0;
    private static final double BOTTOM_DRAG_ZONE = 12.0;
    private static final double CARD_RADIUS = 12.0;
    private static final double ANIM_TAU_SECONDS = 0.085;
    // Невидимая сетка притяжения. Карточка 224×60 — это 8×3 клетки сетки,
    // поэтому и края, и центры карточек попадают на узлы; вложенные уровни
    // используют ту же сетку, умноженную на масштаб своего scope.
    private static final double SNAP_GRID_X = 28.0;
    private static final double SNAP_GRID_Y = 20.0;

    public interface NodeCreateHandler {
        void create(Long parentId, double x, double y);

        default void createRoot(long treeId, double x, double y) {
            create(null, x, y);
        }
    }

    private enum HitKind {
        NONE,
        TASK,
        TREE_START,
        OUT_PORT,
        ENTRY_HANDLE,
        EMPTY_INNER,
        COMPLETE_TOGGLE
    }

    private record GateState(
            int requiredDone,
            int requiredTotal,
            int alternativeDone,
            int alternativeTotal
    ) {
        boolean visible() {
            return requiredTotal + alternativeTotal >= 2;
        }

        boolean satisfied() {
            return requiredDone == requiredTotal
                    && (alternativeTotal == 0 || alternativeDone > 0);
        }

        String text() {
            StringBuilder builder = new StringBuilder();
            if (requiredTotal > 0) {
                builder.append("И ").append(requiredDone).append('/').append(requiredTotal);
            }
            if (alternativeTotal > 0) {
                if (builder.length() > 0) {
                    builder.append(" · ");
                }
                builder.append("ИЛИ ").append(alternativeDone).append('/').append(alternativeTotal);
            }
            return builder.toString();
        }
    }

    private record Hit(HitKind kind, Long taskId, Long treeId, ScopeKey scope) {
        private static Hit none() {
            return new Hit(HitKind.NONE, null, null, null);
        }
    }

    private record ScopeKey(Long parentId, Long treeId) {
        static ScopeKey child(long parentId) {
            return new ScopeKey(parentId, null);
        }

        static ScopeKey root(long treeId) {
            return new ScopeKey(null, treeId);
        }

        boolean isRoot() {
            return parentId == null;
        }
    }

    private enum ArrowStyle {
        THICK,
        THIN,
        ENTRY
    }

    private record ArrowSpec(
            double x1,
            double y1,
            double x2,
            double y2,
            double fromHalfWidth,
            double toHalfWidth,
            ArrowStyle style,
            Color color,
            double alpha,
            double gridScale,
            Long dependencyFromId,
            Long dependencyToId,
            boolean dashed,
            boolean dashDot,
            Long targetTaskId,
            Long sourceTaskId
    ) {
        ArrowSpec withEnd(double newX2, double newY2) {
            return new ArrowSpec(x1, y1, newX2, newY2, fromHalfWidth, toHalfWidth,
                    style, color, alpha, gridScale, dependencyFromId, dependencyToId,
                    dashed, dashDot, targetTaskId, sourceTaskId);
        }

        ArrowSpec withStart(double newX1) {
            return new ArrowSpec(newX1, y1, x2, y2, fromHalfWidth, toHalfWidth,
                    style, color, alpha, gridScale, dependencyFromId, dependencyToId,
                    dashed, dashDot, targetTaskId, sourceTaskId);
        }
    }

    private record ArrowHit(
            ArrowSpec arrow,
            Point2D.Double end,
            double distance,
            boolean endpoint,
            int segmentIndex
    ) {
    }

    private record LinkKey(
            String kind,
            long anchorTaskId,
            long fromTaskId,
            long toTaskId
    ) {
    }

    private record ClosestSegment(double distance, int index, double x, double y) {
    }

    private record RouteHandle(Point2D.Double point, double angle) {
    }

    private record BottomArrow(double worldX, double worldY, double alpha, boolean completed, Long taskId) {
    }

    private record Underline(double x1, double x2, double y) {
    }

    private static final class Box {
        double x;
        double y;
        double w;
        double h;

        Box(double x, double y, double w, double h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    private static final class NodeMeasure {
        double width = CARD_W;
        double height = CARD_H;
        ScopeMeasure childScope;
    }

    private static final class ScopeMeasure {
        double width;
        double height;
        Map<Long, Point2D.Double> localPositions = new HashMap<>();
    }

    private final TaskService taskService;
    private final GraphService graphService;
    private final LayoutRepository layoutRepository;
    private final Runnable onDataChanged;
    private final LongConsumer onSelect;
    private final NodeCreateHandler onCreateAt;
    private final LongConsumer onEditTask;
    private final Consumer<String> onStatus;

    private final Map<Long, Task> tasks = new LinkedHashMap<>();
    private final Map<Long, TaskTree> trees = new LinkedHashMap<>();
    private final Map<ScopeKey, List<Task>> childrenByScope = new HashMap<>();
    private final Map<ScopeKey, List<TaskDependency>> depsByScope = new HashMap<>();
    private final Map<Long, ScopeKey> scopeByTask = new HashMap<>();
    private final Map<Long, TaskPosition> positions = new HashMap<>();
    private final Map<Long, Point2D.Double> manualPositions = new HashMap<>();
    private final Map<Long, Integer> depths = new HashMap<>();
    private final Map<Long, Double> progress = new HashMap<>();
    private final Set<Long> readyIds = new HashSet<>();
    private final Set<Long> blockedIds = new HashSet<>();
    private final Set<Long> completedIds = new HashSet<>();
    private List<TaskDependency> dependencies = new ArrayList<>();
    private List<TaskEntry> entries = new ArrayList<>();
    private final Set<Long> exitTaskIds = new HashSet<>();
    private Long mainTreeId;

    private final Map<Long, Box> boxes = new HashMap<>();
    private final Map<ScopeKey, Point2D.Double> scopeOrigins = new HashMap<>();
    private final Map<Long, Point2D.Double> childOrigins = new HashMap<>();
    private final Map<Long, Underline> underlines = new HashMap<>();
    private final Map<Long, NodeMeasure> measures = new HashMap<>();
    private final Map<ScopeKey, ScopeMeasure> scopeMeasures = new HashMap<>();
    private List<ArrowSpec> arrows = List.of();
    private final Map<LinkKey, List<Point2D.Double>> manualArrowRoutes = new HashMap<>();
    private List<BottomArrow> bottomArrows = List.of();
    private List<Point2D.Double> lastCompletionArrowStarts = List.of();

    private Long selectedTaskId;
    private Long activeExpandId;
    private Long hoveredTaskId;
    private Long hoveredLinkTargetId;
    private Long hoveredPortTaskId;
    private Long hoveredEntryParentId;
    private Long draggingTreeId;
    private Point2D.Double dragStartWorld;
    private Point2D.Double dragStartTreePosition;
    private boolean draggingMoved;
    private Long draggingTaskId;
    private Point2D.Double dragStartLocal;
    private Point2D.Double dragVisualLocal;
    private boolean draggingTaskMoved;
    private boolean dragJustMoved;
    private Long linkingFromId;
    private ScopeKey linkingScope;
    private Point2D.Double linkSourceWorld;
    private boolean linkingToBottom;
    private boolean linkingFromEntry;
    private Long hoveredArrowFromId;
    private Long hoveredArrowToId;
    private Long retargetFromId;
    private Long retargetOldToId;
    private ScopeKey retargetScope;
    private Point2D.Double retargetSourceWorld;
    private double retargetFromHalfWidth;
    private double retargetGridScale = 1.0;
    private ArrowStyle retargetStyle = ArrowStyle.THIN;
    private boolean retargetDashed;
    private boolean retargetDashDot;
    private boolean retargetEntry;
    private Long retargetTargetId;
    private Point2D.Double mouseWorld;
    private boolean panning;
    private Point panAnchorScreen;
    private double panAnchorPanX;
    private double panAnchorPanY;
    private LinkKey draggingRouteKey;
    private List<Point2D.Double> draggingRouteBasePoints;
    private int draggingRouteSegment = -1;
    private Point2D.Double draggingRouteStartWorld;
    private double draggingRouteGridScale = 1.0;
    private boolean draggingRouteMoved;

    private double zoom = DEFAULT_ZOOM;
    private double panX;
    private double panY;
    private boolean viewInitialized;
    private Timer animationTimer;
    private long lastAnimationNanos;

    public GraphCanvas(
            TaskService taskService,
            GraphService graphService,
            LayoutRepository layoutRepository,
            Runnable onDataChanged,
            LongConsumer onSelect,
            BiConsumer<Double, Double> onEmptyDoubleClick,
            LongConsumer onEditTask,
            Consumer<String> onStatus
    ) {
        this(
                taskService,
                graphService,
                layoutRepository,
                onDataChanged,
                onSelect,
                (parentId, x, y) -> {
                    if (parentId == null) {
                        onEmptyDoubleClick.accept(x, y);
                    }
                },
                onEditTask,
                onStatus
        );
    }

    public GraphCanvas(
            TaskService taskService,
            GraphService graphService,
            LayoutRepository layoutRepository,
            Runnable onDataChanged,
            LongConsumer onSelect,
            NodeCreateHandler onCreateAt,
            LongConsumer onEditTask,
            Consumer<String> onStatus
    ) {
        this.taskService = taskService;
        this.graphService = graphService;
        this.layoutRepository = layoutRepository;
        this.onDataChanged = onDataChanged;
        this.onSelect = onSelect;
        this.onCreateAt = onCreateAt;
        this.onEditTask = onEditTask;
        this.onStatus = onStatus;

        setBackground(OmarchyTheme.BG);
        setPreferredSize(new Dimension(900, 700));
        setFocusable(true);
        setCursor(Cursor.getDefaultCursor());

        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                handleMousePressed(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                handleMouseReleased(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                handleMouseClicked(e);
            }
        });
        addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseDragged(MouseEvent e) {
                handleMouseDragged(e);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                handleMouseMoved(e);
            }
        });
        addMouseWheelListener(this::handleMouseWheel);
    }

    @Override
    public void removeNotify() {
        stopAnimationTimer();
        super.removeNotify();
    }

    public void reloadData() {
        List<Task> allTasks = taskService.findAll();
        tasks.clear();
        for (Task task : allTasks) {
            tasks.put(task.getId(), task);
        }

        loadTrees();
        rebuildScopes();
        loadDependencies();
        loadEntries();
        loadPositions();
        loadManualPositions();
        loadManualArrowRoutes();
        loadExits();
        computeDepths();

        readyIds.clear();
        for (Task task : graphService.getReadyTasks()) {
            readyIds.add(task.getId());
        }
        blockedIds.clear();
        for (Task task : graphService.getBlockedTasks()) {
            blockedIds.add(task.getId());
        }
        completedIds.clear();
        completedIds.addAll(graphService.getCompletedTaskIds());

        progress.keySet().retainAll(tasks.keySet());
        for (Task task : tasks.values()) {
            if (!progress.containsKey(task.getId())) {
                progress.put(task.getId(), targetProgress(task));
            }
        }
        updateExpansionAnimation();

        if (selectedTaskId != null && !tasks.containsKey(selectedTaskId)) {
            selectedTaskId = null;
        }
        if (linkingFromId != null && !tasks.containsKey(linkingFromId)) {
            linkingFromId = null;
            linkingScope = null;
            linkingToBottom = false;
            linkingFromEntry = false;
        }
        if (activeExpandId != null && !tasks.containsKey(activeExpandId)) {
            activeExpandId = null;
        }
        if (hoveredTaskId != null && !tasks.containsKey(hoveredTaskId)) {
            hoveredTaskId = null;
        }
        if (hoveredLinkTargetId != null && !tasks.containsKey(hoveredLinkTargetId)) {
            hoveredLinkTargetId = null;
        }
        if (hoveredPortTaskId != null && !tasks.containsKey(hoveredPortTaskId)) {
            hoveredPortTaskId = null;
        }
        if (hoveredEntryParentId != null && !tasks.containsKey(hoveredEntryParentId)) {
            hoveredEntryParentId = null;
        }
        if (!dependencyExists(hoveredArrowFromId, hoveredArrowToId)) {
            hoveredArrowFromId = null;
            hoveredArrowToId = null;
        }
        if (retargetFromId != null && !dependencyExists(retargetFromId, retargetOldToId)) {
            clearRetargetState();
        }
        if (retargetTargetId != null && !tasks.containsKey(retargetTargetId)) {
            retargetTargetId = null;
        }
        manualPositions.keySet().retainAll(tasks.keySet());
        if (draggingTreeId != null && !trees.containsKey(draggingTreeId)) {
            draggingTreeId = null;
        }
        if (draggingTaskId != null && !tasks.containsKey(draggingTaskId)) {
            draggingTaskId = null;
            dragStartLocal = null;
            dragVisualLocal = null;
            draggingTaskMoved = false;
        }
        if (draggingRouteKey != null
                && (!tasks.containsKey(draggingRouteKey.anchorTaskId())
                || !tasks.containsKey(draggingRouteKey.toTaskId()))) {
            clearRouteDragState();
        }
        rebuildLayout();
        repaint();
    }

    private void loadTrees() {
        trees.clear();
        if (taskService.supportsTrees()) {
            taskService.ensureMainTree();
            for (TaskTree tree : taskService.findAllTrees()) {
                trees.put(tree.id(), tree);
            }
        }
        if (trees.isEmpty()) {
            TaskTree fallback = new TaskTree(FALLBACK_TREE_ID, TaskTree.MAIN_NAME, true, 0.0, 0.0);
            trees.put(fallback.id(), fallback);
        }
        mainTreeId = trees.values().stream()
                .filter(TaskTree::main)
                .map(TaskTree::id)
                .findFirst()
                .orElseGet(() -> trees.keySet().iterator().next());
    }

    private void rebuildScopes() {
        childrenByScope.clear();
        scopeByTask.clear();
        for (Task task : tasks.values()) {
            Long parentId = task.getParentId();
            ScopeKey scope = parentId != null && tasks.containsKey(parentId)
                    ? ScopeKey.child(parentId)
                    : ScopeKey.root(resolveTreeId(task));
            scopeByTask.put(task.getId(), scope);
            childrenByScope.computeIfAbsent(scope, key -> new ArrayList<>()).add(task);
        }
    }

    private void loadDependencies() {
        dependencies = taskService.findAllDependencies();
        depsByScope.clear();
        for (TaskDependency dependency : dependencies) {
            Task from = tasks.get(dependency.fromId());
            Task to = tasks.get(dependency.toId());
            if (from == null || to == null) {
                continue;
            }
            ScopeKey fromScope = scopeByTask.get(from.getId());
            ScopeKey toScope = scopeByTask.get(to.getId());
            if (Objects.equals(fromScope, toScope)) {
                depsByScope.computeIfAbsent(fromScope, key -> new ArrayList<>()).add(dependency);
            }
        }
    }

    private void loadEntries() {
        if (!taskService.supportsEntries()) {
            entries = new ArrayList<>();
            return;
        }
        try {
            entries = new ArrayList<>(taskService.findAllEntries());
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить входные линии", e);
            entries = new ArrayList<>();
        }
    }

    private void loadPositions() {
        positions.clear();
        for (TaskPosition position : layoutRepository.findAll()) {
            if (tasks.containsKey(position.taskId())) {
                positions.put(position.taskId(), position);
            }
        }
    }

    private void loadManualPositions() {
        manualPositions.clear();
        if (!(layoutRepository instanceof ManualLayoutRepository manualRepository)) {
            return;
        }
        try {
            for (TaskPosition position : manualRepository.findAllManualPositions()) {
                if (tasks.containsKey(position.taskId())) {
                    manualPositions.put(position.taskId(), new Point2D.Double(position.x(), position.y()));
                }
            }
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить ручные позиции задач", e);
        }
    }

    private void loadManualArrowRoutes() {
        manualArrowRoutes.clear();
        if (!(layoutRepository instanceof ArrowRouteRepository routeRepository)) {
            return;
        }
        try {
            Map<LinkKey, List<ArrowRoute>> grouped = new LinkedHashMap<>();
            for (ArrowRoute route : routeRepository.findAllArrowRoutes()) {
                LinkKey key = new LinkKey(
                        route.linkKind(), route.anchorTaskId(), route.fromTaskId(), route.toTaskId());
                grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(route);
            }
            for (Map.Entry<LinkKey, List<ArrowRoute>> entry : grouped.entrySet()) {
                List<ArrowRoute> rows = new ArrayList<>(entry.getValue());
                rows.sort(java.util.Comparator.comparingInt(ArrowRoute::pointOrder));
                List<Point2D.Double> offsets = new ArrayList<>();
                for (ArrowRoute row : rows) {
                    offsets.add(new Point2D.Double(row.dx(), row.dy()));
                }
                if (!offsets.isEmpty()) {
                    manualArrowRoutes.put(entry.getKey(), List.copyOf(offsets));
                }
            }
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить ручные маршруты стрелок", e);
        }
    }

    private void loadExits() {
        exitTaskIds.clear();
        try {
            for (Long taskId : taskService.findExitTaskIds()) {
                if (tasks.containsKey(taskId)) {
                    exitTaskIds.add(taskId);
                }
            }
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить стрелки выхода из подгрупп", e);
        }
    }

    private void computeDepths() {
        depths.clear();
        for (Task task : tasks.values()) {
            List<Task> chain = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            Task current = task;
            while (current != null && seen.add(current.getId())) {
                chain.add(current);
                current = current.getParentId() == null ? null : tasks.get(current.getParentId());
            }
            depths.put(task.getId(), Math.max(1, chain.size()));
        }
    }

    private Long resolveTreeId(Task task) {
        Set<Long> seen = new HashSet<>();
        Task current = task;
        while (current != null && seen.add(current.getId())) {
            Long treeId = current.getTreeId();
            if (treeId != null && trees.containsKey(treeId)) {
                return treeId;
            }
            current = current.getParentId() == null ? null : tasks.get(current.getParentId());
        }
        return mainTreeId != null ? mainTreeId : FALLBACK_TREE_ID;
    }

    public void setSelectedTaskId(Long selectedTaskId) {
        this.selectedTaskId = selectedTaskId;
        repaint();
    }

    public void expandTask(long taskId) {
        Task task = tasks.get(taskId);
        if (task == null || !isExpandable(task)) {
            return;
        }
        viewInitialized = true;
        double required = thresholdForDepth(depthOf(taskId)) * 1.01;
        if (zoom < required) {
            zoom = Math.min(MAX_ZOOM, required);
            updateExpansionAnimation();
            rebuildLayout();
            repaint();
        }
    }

    public void collapseTask(long taskId) {
        Task task = tasks.get(taskId);
        if (task == null) {
            return;
        }
        double threshold = thresholdForDepth(depthOf(taskId));
        double target = Math.max(MIN_ZOOM, threshold * 0.97);
        if (zoom > target) {
            zoom = target;
            updateExpansionAnimation();
            rebuildLayout();
            repaint();
        }
    }

    public boolean isExpanded(long taskId) {
        Task task = tasks.get(taskId);
        return task != null && isExpandable(task) && progressFor(taskId) >= 0.5;
    }

    /** Самая глубокая (самая маленькая на экране) открытая задача или null для верхнего уровня. */
    public Long creationParentId() {
        Task best = null;
        int bestDepth = -1;
        double bestArea = Double.MAX_VALUE;
        for (Task task : tasks.values()) {
            if (!isExpanded(task.getId()) || !isTaskVisible(task)) {
                continue;
            }
            int depth = depthOf(task.getId());
            Box box = boxes.get(task.getId());
            double area = box == null ? Double.MAX_VALUE : box.w * box.h;
            if (depth > bestDepth || (depth == bestDepth && area < bestArea)) {
                best = task;
                bestDepth = depth;
                bestArea = area;
            }
        }
        return best == null ? null : best.getId();
    }

    public Point2D.Double newTaskPosition() {
        return newRootTaskPosition(mainTreeId == null ? FALLBACK_TREE_ID : mainTreeId);
    }

    public Point2D.Double newRootTaskPosition(long treeId) {
        TaskTree tree = trees.get(treeId);
        if (tree == null) {
            tree = trees.get(mainTreeId);
        }
        if (tree == null) {
            return new Point2D.Double(80.0, 80.0);
        }
        return new Point2D.Double(
                Math.max(MIN_LOCAL, tree.x() - CARD_W / 2.0),
                Math.max(MIN_LOCAL, tree.y() + START_H + START_GAP)
        );
    }

    public Point2D.Double newSubtaskPosition(long parentId) {
        return new Point2D.Double(0.0, TITLE_ZONE);
    }

    public void focusTask(long taskId) {
        if (!tasks.containsKey(taskId)) {
            return;
        }
        viewInitialized = true;
        int depth = depthOf(taskId);
        double required = depth <= 1 ? zoom : thresholdForDepth(depth - 1) * 1.02;
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, Math.max(zoom, required)));
        snapAnimationsInternal();
        rebuildLayout();
        Box box = boxes.get(taskId);
        double width = getWidth() > 0 ? getWidth() : 900;
        double height = getHeight() > 0 ? getHeight() : 650;
        if (box != null) {
            panX = width / 2.0 - (box.x + box.w / 2.0) * zoom;
            panY = height / 2.0 - (box.y + box.h / 2.0) * zoom;
        }
        repaint();
    }

    public void focusTree(long treeId) {
        TaskTree tree = trees.get(treeId);
        if (tree == null) {
            return;
        }
        viewInitialized = true;
        fitTreeInView(treeId);
        repaint();
    }

    public void resetView() {
        viewInitialized = true;
        if (mainTreeId != null && trees.containsKey(mainTreeId)) {
            fitTreeInView(mainTreeId);
        } else {
            zoom = DEFAULT_ZOOM;
            panX = getWidth() / 2.0;
            panY = 72.0;
            snapAnimationsInternal();
        }
        repaint();
    }

    private void fitTreeInView(long treeId) {
        TaskTree tree = trees.get(treeId);
        if (tree == null) {
            return;
        }
        zoom = Math.min(zoom, thresholdForDepth(1) * 0.9);
        snapAnimationsInternal();
        rebuildLayout();

        double width = getWidth() > 0 ? getWidth() : 900;
        double height = getHeight() > 0 ? getHeight() : 650;
        double minX = tree.x() - START_W / 2.0;
        double maxX = tree.x() + START_W / 2.0;
        double minY = tree.y();
        double maxY = tree.y() + START_H;
        for (Task task : childrenByScope.getOrDefault(ScopeKey.root(treeId), List.of())) {
            Box box = boxes.get(task.getId());
            if (box == null) {
                continue;
            }
            minX = Math.min(minX, box.x);
            maxX = Math.max(maxX, box.x + box.w);
            minY = Math.min(minY, box.y);
            maxY = Math.max(maxY, box.y + box.h);
        }
        double padding = 44.0;
        double worldW = Math.max(1.0, maxX - minX);
        double worldH = Math.max(1.0, maxY - minY);
        double fit = Math.min(1.0, Math.min(
                (width - padding * 2.0) / worldW,
                (height - padding * 2.0) / worldH
        ));
        if (!Double.isFinite(fit) || fit <= 0) {
            fit = 1.0;
        }
        zoom = Math.max(MIN_ZOOM, Math.min(DEFAULT_ZOOM, fit));
        double centerX = (minX + maxX) / 2.0;
        panX = width / 2.0 - centerX * zoom;
        double scaledHeight = worldH * zoom;
        double top = scaledHeight <= height - 120.0
                ? 58.0
                : Math.max(padding, (height - scaledHeight) / 2.0);
        panY = top - minY * zoom;
        snapAnimationsInternal();
        rebuildLayout();
    }

    public double getZoom() {
        return zoom;
    }

    public void setZoom(double newZoom) {
        setZoomAt(newZoom, getWidth() / 2.0, getHeight() / 2.0);
    }

    public void zoomIn() {
        setZoom(zoom * 1.22);
    }

    public void zoomOut() {
        setZoom(zoom / 1.22);
    }

    private void setZoomAt(double requested, double anchorX, double anchorY) {
        viewInitialized = true;
        double clamped = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, requested));
        if (Math.abs(clamped - zoom) < 1e-9) {
            return;
        }
        double worldX = (anchorX - panX) / zoom;
        double worldY = (anchorY - panY) / zoom;
        zoom = clamped;
        panX = anchorX - worldX * zoom;
        panY = anchorY - worldY * zoom;
        updateExpansionAnimation();
        rebuildLayout();
        repaint();
    }

    public void snapAnimations() {
        snapAnimationsInternal();
        rebuildLayout();
        repaint();
    }

    private void snapAnimationsInternal() {
        stopAnimationTimer();
        for (Task task : tasks.values()) {
            progress.put(task.getId(), targetProgress(task));
        }
    }

    public Rectangle2D taskScreenBounds(long taskId) {
        ensureLayout();
        Box box = boxes.get(taskId);
        if (box == null) {
            return null;
        }
        return new Rectangle2D.Double(
                box.x * zoom + panX,
                box.y * zoom + panY,
                box.w * zoom,
                box.h * zoom
        );
    }

    public Rectangle2D treeStartScreenBounds(long treeId) {
        TaskTree tree = trees.get(treeId);
        if (tree == null) {
            return null;
        }
        double x = tree.x() - START_W / 2.0;
        return new Rectangle2D.Double(
                x * zoom + panX,
                tree.y() * zoom + panY,
                START_W * zoom,
                START_H * zoom
        );
    }

    public void autoLayout() {
        try {
            reloadData();
            if (layoutRepository instanceof ManualLayoutRepository manualRepository) {
                manualRepository.clearManualPositions();
            }
            if (layoutRepository instanceof ArrowRouteRepository routeRepository) {
                routeRepository.clearArrowRoutes();
            }
            manualArrowRoutes.clear();
            clearRouteDragState();
            manualPositions.clear();
            rebuildLayout();
            int laidOut = 0;
            for (Map.Entry<Long, Box> entry : boxes.entrySet()) {
                Box box = entry.getValue();
                layoutRepository.savePosition(entry.getKey(), box.x, box.y);
                laidOut++;
            }
            reloadData();
            onStatus.accept("Вертикальная раскладка применена: " + laidOut + " задач");
        } catch (ValidationException e) {
            showError(e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось сохранить авто-раскладку", e);
            showError("Ошибка сохранения раскладки: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- геометрия

    private boolean hasDescription(Task task) {
        return task.getDescription() != null && !task.getDescription().isBlank();
    }

    private boolean hasChildren(long taskId) {
        return !childrenByScope.getOrDefault(ScopeKey.child(taskId), List.of()).isEmpty();
    }

    private boolean isExpandable(Task task) {
        return hasChildren(task.getId()) || hasDescription(task);
    }

    private int depthOf(long taskId) {
        Integer depth = depths.get(taskId);
        return depth == null ? 1 : depth;
    }

    private double baseExpandZoom() {
        double width = getWidth() > 0 ? getWidth() : 900.0;
        return Math.max(1.05, width * 0.5 / CARD_W);
    }

    private double thresholdForDepth(int depth) {
        return baseExpandZoom() * Math.pow(EXPAND_STEP, Math.max(0, depth - 1));
    }

    private double taskScale(long taskId) {
        return 1.0 / Math.pow(CHILD_SCALE, Math.max(0, depthOf(taskId) - 1));
    }

    private double scopeScale(ScopeKey scope) {
        if (scope.parentId() == null) {
            return 1.0;
        }
        return 1.0 / Math.pow(CHILD_SCALE, depthOf(scope.parentId()));
    }

    private double targetProgress(Task task) {
        if (!isExpandable(task)) {
            return 0.0;
        }
        if (zoom < thresholdForDepth(depthOf(task.getId())) - 1e-9 || activeExpandId == null) {
            return 0.0;
        }
        Long current = activeExpandId;
        Set<Long> seen = new HashSet<>();
        while (current != null && seen.add(current)) {
            if (current.equals(task.getId())) {
                return 1.0;
            }
            Task active = tasks.get(current);
            current = active == null ? null : active.getParentId();
        }
        return 0.0;
    }

    private double progressFor(long taskId) {
        Double value = progress.get(taskId);
        if (value != null) {
            return value;
        }
        Task task = tasks.get(taskId);
        return task == null ? 0.0 : targetProgress(task);
    }

    private double headerHeight(Task task) {
        return (TITLE_ZONE + (hasDescription(task) ? DESC_ZONE : 0.0)) * taskScale(task.getId());
    }

    private void updateExpansionAnimation() {
        if (!isDisplayable()) {
            for (Task task : tasks.values()) {
                progress.put(task.getId(), targetProgress(task));
            }
            stopAnimationTimer();
            return;
        }
        boolean needed = false;
        for (Task task : tasks.values()) {
            double target = targetProgress(task);
            double current = progressFor(task.getId());
            if (Math.abs(target - current) > 1e-6) {
                needed = true;
                break;
            }
        }
        if (needed) {
            ensureAnimationTimer();
        } else {
            stopAnimationTimer();
        }
    }

    private void ensureAnimationTimer() {
        if (animationTimer == null) {
            animationTimer = new Timer(16, e -> tickAnimations());
            animationTimer.setCoalesce(true);
        }
        if (!animationTimer.isRunning()) {
            lastAnimationNanos = 0L;
            animationTimer.start();
        }
    }

    private void stopAnimationTimer() {
        if (animationTimer != null && animationTimer.isRunning()) {
            animationTimer.stop();
        }
        lastAnimationNanos = 0L;
    }

    private void tickAnimations() {
        long nowNanos = System.nanoTime();
        double dt = lastAnimationNanos == 0L
                ? 0.016
                : Math.max(0.001, Math.min(0.10, (nowNanos - lastAnimationNanos) / 1_000_000_000.0));
        lastAnimationNanos = nowNanos;
        double factor = 1.0 - Math.exp(-dt / ANIM_TAU_SECONDS);
        boolean any = false;
        double minStep = Math.min(0.5, dt * 3.0);
        for (Task task : tasks.values()) {
            double target = targetProgress(task);
            double current = progressFor(task.getId());
            double next = approach(current, target, factor, minStep);
            if (Math.abs(next - current) > 1e-5) {
                progress.put(task.getId(), next);
                any = true;
            }
            if (Math.abs(next - target) < 1e-4) {
                progress.put(task.getId(), target);
            }
        }
        layoutPass();
        if (any) {
            repaint();
        } else {
            stopAnimationTimer();
        }
    }

    private static double approach(double current, double target, double factor, double minStep) {
        if (current < target) {
            return Math.min(target, current + Math.max((target - current) * factor, minStep));
        }
        if (current > target) {
            return Math.max(target, current - Math.max((current - target) * factor, minStep));
        }
        return target;
    }

    private void ensureLayout() {
        if (boxes.isEmpty() && !tasks.isEmpty()) {
            rebuildLayout();
        }
    }

    private void rebuildLayout() {
        layoutPass();
        Long candidate = pickCenteredTask();
        if (!Objects.equals(candidate, activeExpandId)) {
            activeExpandId = candidate;
        }
        if (!isDisplayable()) {
            boolean changed = false;
            for (Task task : tasks.values()) {
                double target = targetProgress(task);
                double current = progressFor(task.getId());
                if (Math.abs(target - current) > 1e-9 || !progress.containsKey(task.getId())) {
                    progress.put(task.getId(), target);
                    changed = true;
                }
            }
            if (changed) {
                layoutPass();
            }
            stopAnimationTimer();
        } else {
            updateExpansionAnimation();
        }
    }

    private Long pickCenteredTask() {
        if (tasks.isEmpty()) {
            return null;
        }
        double width = getWidth() > 0 ? getWidth() : 900.0;
        double height = getHeight() > 0 ? getHeight() : 650.0;
        double centerX = width / 2.0;
        double centerY = height / 2.0;
        Long insideBest = null;
        int insideDepth = -1;
        double insideArea = Double.MAX_VALUE;
        Long nearBest = null;
        double nearDistance = CENTER_PICK_PX;
        for (Task task : tasks.values()) {
            if (!isTaskVisible(task)) {
                continue;
            }
            if (zoom < thresholdForDepth(depthOf(task.getId())) - 1e-9) {
                continue;
            }
            Box box = boxes.get(task.getId());
            if (box == null) {
                continue;
            }
            double sx1 = box.x * zoom + panX;
            double sy1 = box.y * zoom + panY;
            double sx2 = (box.x + box.w) * zoom + panX;
            double sy2 = (box.y + box.h) * zoom + panY;
            double dx = centerX < sx1 ? sx1 - centerX : (centerX > sx2 ? centerX - sx2 : 0.0);
            double dy = centerY < sy1 ? sy1 - centerY : (centerY > sy2 ? centerY - sy2 : 0.0);
            double distance = Math.hypot(dx, dy);
            int depth = depthOf(task.getId());
            if (distance <= 0.5) {
                double area = Math.max(1.0, (sx2 - sx1) * (sy2 - sy1));
                if (depth > insideDepth || (depth == insideDepth && area < insideArea)) {
                    insideBest = task.getId();
                    insideDepth = depth;
                    insideArea = area;
                }
            } else if (distance < nearDistance) {
                nearDistance = distance;
                nearBest = task.getId();
            }
        }
        return insideBest != null ? insideBest : nearBest;
    }

    private boolean isTaskVisible(Task task) {
        Long parentId = task.getParentId();
        Set<Long> seen = new HashSet<>();
        while (parentId != null && seen.add(parentId)) {
            if (progressFor(parentId) <= 0.15) {
                return false;
            }
            Task parent = tasks.get(parentId);
            parentId = parent == null ? null : parent.getParentId();
        }
        return true;
    }

    private void layoutPass() {
        boxes.clear();
        scopeOrigins.clear();
        childOrigins.clear();
        measures.clear();
        scopeMeasures.clear();
        List<ArrowSpec> computedArrows = new ArrayList<>();
        List<BottomArrow> computedBottom = new ArrayList<>();

        for (TaskTree tree : trees.values()) {
            ScopeKey rootScope = ScopeKey.root(tree.id());
            ScopeMeasure rootMeasure = measureScope(rootScope, new HashSet<>());
            placeScope(rootScope, tree.x(), tree.y() + START_H + START_GAP, rootMeasure);

        }

        updateUnderlines();
        for (TaskTree tree : trees.values()) {
            collectScopeArrows(ScopeKey.root(tree.id()), true, computedArrows);
        }
        for (Long exitTaskId : exitTaskIds) {
            Task source = tasks.get(exitTaskId);
            Box box = boxes.get(exitTaskId);
            if (source == null || box == null) {
                continue;
            }
            double alpha = exitVisibility(source);
            if (alpha <= 0.02) {
                continue;
            }
            computedBottom.add(new BottomArrow(
                    box.x + box.w / 2.0,
                    box.y + box.h,
                    alpha,
                    completedIds.contains(exitTaskId),
                    exitTaskId
            ));
        }
        spreadSourcePorts(computedArrows);
        spreadTargetPorts(computedArrows);
        arrows = List.copyOf(computedArrows);
        bottomArrows = List.copyOf(computedBottom);
        List<Point2D.Double> starts = new ArrayList<>();
        for (ArrowSpec arrow : arrows) {
            if (arrow.style() == ArrowStyle.THICK) {
                starts.add(new Point2D.Double(arrow.x1(), arrow.y1()));
            }
        }
        for (BottomArrow arrow : bottomArrows) {
            starts.add(new Point2D.Double(arrow.worldX(), arrow.worldY()));
        }
        lastCompletionArrowStarts = List.copyOf(starts);
    }

    private ScopeMeasure measureScope(ScopeKey scope, Set<ScopeKey> stack) {
        if (scopeMeasures.containsKey(scope)) {
            return scopeMeasures.get(scope);
        }
        if (!stack.add(scope)) {
            ScopeMeasure empty = new ScopeMeasure();
            return empty;
        }
        List<Task> scopeTasks = childrenByScope.getOrDefault(scope, List.of());
        for (Task task : scopeTasks) {
            measureTask(task, stack);
        }

        List<TaskDependency> scopeDeps = depsByScope.getOrDefault(scope, List.of());
        Map<Long, Integer> layerByTask = new LinkedHashMap<>();
        for (Task task : scopeTasks) {
            layerByTask.put(task.getId(), 0);
        }
        int guard = Math.max(1, scopeTasks.size());
        for (int iteration = 0; iteration < guard; iteration++) {
            boolean changed = false;
            for (TaskDependency dep : scopeDeps) {
                Integer fromLayer = layerByTask.get(dep.fromId());
                Integer toLayer = layerByTask.get(dep.toId());
                if (fromLayer == null || toLayer == null) {
                    continue;
                }
                if (toLayer < fromLayer + 1 && fromLayer + 1 < guard) {
                    layerByTask.put(dep.toId(), fromLayer + 1);
                    changed = true;
                }
            }
            if (!changed) {
                break;
            }
        }

        Map<Integer, List<Task>> byLayer = new TreeMap<>();
        for (Task task : scopeTasks) {
            byLayer.computeIfAbsent(layerByTask.getOrDefault(task.getId(), 0), key -> new ArrayList<>())
                    .add(task);
        }

        double scale = scopeScale(scope);
        double gapX = GAP_X * scale;
        double gapY = GAP_Y * scale;
        ScopeMeasure scopeMeasure = new ScopeMeasure();
        Map<Long, Point2D.Double> local = new HashMap<>();
        double y = 0.0;
        double maxWidth = 0.0;
        Map<Long, Double> centerXByTask = new HashMap<>();

        for (Map.Entry<Integer, List<Task>> entry : byLayer.entrySet()) {
            List<Task> layerTasks = entry.getValue();
            layerTasks.sort((a, b) -> {
                double ax = barycenter(a, scopeDeps, centerXByTask);
                double bx = barycenter(b, scopeDeps, centerXByTask);
                int cmp = Double.compare(ax, bx);
                return cmp != 0 ? cmp : Long.compare(a.getId(), b.getId());
            });
            double totalWidth = 0.0;
            double maxHeight = 0.0;
            for (Task task : layerTasks) {
                NodeMeasure measure = measures.get(task.getId());
                totalWidth += measure == null ? CARD_W * scale : measure.width;
                maxHeight = Math.max(maxHeight, measure == null ? CARD_H * scale : measure.height);
            }
            totalWidth += gapX * Math.max(0, layerTasks.size() - 1);
            double x = -totalWidth / 2.0;
            for (Task task : layerTasks) {
                NodeMeasure measure = measures.get(task.getId());
                double width = measure == null ? CARD_W * scale : measure.width;
                double height = measure == null ? CARD_H * scale : measure.height;
                double snappedX = snapCoordinate(x, SNAP_GRID_X * scale);
                double snappedY = snapCoordinate(y + (maxHeight - height) / 2.0, SNAP_GRID_Y * scale);
                local.put(task.getId(), new Point2D.Double(snappedX, snappedY));
                centerXByTask.put(task.getId(), snappedX + width / 2.0);
                x += width + gapX;
            }
            maxWidth = Math.max(maxWidth, totalWidth);
            y += maxHeight + gapY;
        }

        scopeMeasure.width = scopeTasks.isEmpty() ? 0.0 : maxWidth;
        scopeMeasure.height = scopeTasks.isEmpty() ? 0.0 : Math.max(0.0, y - gapY);
        scopeMeasure.localPositions = local;
        stack.remove(scope);
        scopeMeasures.put(scope, scopeMeasure);
        return scopeMeasure;
    }

    private double barycenter(Task task, List<TaskDependency> deps, Map<Long, Double> centerXByTask) {
        double sum = 0.0;
        int count = 0;
        for (TaskDependency dep : deps) {
            if (dep.toId() == task.getId()) {
                Double cx = centerXByTask.get(dep.fromId());
                if (cx != null) {
                    sum += cx;
                    count++;
                }
            }
        }
        return count == 0 ? Double.MAX_VALUE / 2.0 : sum / count;
    }

    private void measureTask(Task task, Set<ScopeKey> stack) {
        if (measures.containsKey(task.getId())) {
            return;
        }
        double p = progressFor(task.getId());
        double scale = taskScale(task.getId());
        NodeMeasure measure = new NodeMeasure();
        double collapsedWidth = CARD_W * scale;
        double collapsedHeight = CARD_H * scale;
        double expandedWidth = collapsedWidth;
        double expandedHeight = collapsedHeight;
        if (isExpandable(task)) {
            double header = headerHeight(task);
            if (hasChildren(task.getId())) {
                ScopeMeasure child = measureScope(ScopeKey.child(task.getId()), stack);
                measure.childScope = child;
                expandedWidth = Math.max(collapsedWidth, child.width + 24.0 * scale);
                expandedHeight = header + child.height + 16.0 * scale;
            } else {
                expandedHeight = header + 18.0 * scale;
            }
        }
        measure.width = lerp(collapsedWidth, expandedWidth, p);
        measure.height = lerp(collapsedHeight, expandedHeight, p);
        measures.put(task.getId(), measure);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * Math.max(0.0, Math.min(1.0, t));
    }

    private static double snapCoordinate(double value, double step) {
        if (!Double.isFinite(value) || step <= 1e-9) {
            return value;
        }
        return Math.round(value / step) * step;
    }

    /**
     * Мягкое магнитное притяжение: вдали от узла карточка следует за курсором без
     * рывков, а рядом с узлом плавно подтягивается к нему. Окончательная фиксация
     * на узле происходит при отпускании.
     */
    private double magneticCoordinate(double raw, double snapped, double step) {
        double threshold = 10.0 / Math.max(0.05, zoom);
        double delta = snapped - raw;
        double distance = Math.abs(delta);
        if (distance >= threshold || distance >= step / 2.0) {
            return raw;
        }
        double t = 1.0 - distance / threshold;
        return raw + delta * t * t * 0.72;
    }

    private static double ceilToStep(double value, double step) {
        if (!Double.isFinite(value) || step <= 1e-9) {
            return value;
        }
        return Math.ceil(value / step) * step;
    }

    private static double floorToStep(double value, double step) {
        if (!Double.isFinite(value) || step <= 1e-9) {
            return value;
        }
        return Math.floor(value / step) * step;
    }

    private void placeScope(ScopeKey scope, double centerX, double topY, ScopeMeasure measure) {
        scopeOrigins.put(scope, new Point2D.Double(centerX, topY));
        for (Task task : childrenByScope.getOrDefault(scope, List.of())) {
            Point2D.Double manual = manualPositions.get(task.getId());
            Point2D.Double local;
            if (Objects.equals(task.getId(), draggingTaskId) && dragVisualLocal != null) {
                local = dragVisualLocal;
            } else if (manual != null) {
                local = new Point2D.Double(
                        snapCoordinate(manual.x, SNAP_GRID_X * taskScale(task.getId())),
                        snapCoordinate(manual.y, SNAP_GRID_Y * taskScale(task.getId())));
            } else {
                local = measure.localPositions.get(task.getId());
            }
            NodeMeasure taskMeasure = measures.get(task.getId());
            if (local == null || taskMeasure == null) {
                continue;
            }
            Box box = new Box(
                    centerX + local.x,
                    topY + local.y,
                    taskMeasure.width,
                    taskMeasure.height
            );
            boxes.put(task.getId(), box);
            double childTop = box.y + headerHeight(task);
            childOrigins.put(task.getId(), new Point2D.Double(box.x + box.w / 2.0, childTop));
            if (hasChildren(task.getId())) {
                ScopeMeasure childMeasure = taskMeasure.childScope;
                if (childMeasure == null) {
                    childMeasure = measureScope(ScopeKey.child(task.getId()), new HashSet<>());
                }
                placeScope(ScopeKey.child(task.getId()), box.x + box.w / 2.0, childTop, childMeasure);
            }
        }
    }

    private void updateUnderlines() {
        underlines.clear();
        for (Task task : tasks.values()) {
            if (!hasChildren(task.getId())) {
                continue;
            }
            Box box = boxes.get(task.getId());
            if (box != null) {
                underlines.put(task.getId(), underlineFor(task, box));
            }
        }
    }

    private Underline underlineFor(Task task, Box box) {
        double scale = taskScale(task.getId());
        double localWidth = Math.max(CARD_W, box.w / scale);
        int maxWidth = (int) Math.max(80, Math.min(localWidth - 8.0, 620.0));
        Font font = OmarchyTheme.sans(Font.BOLD, 14);
        FontMetrics metrics = getFontMetrics(font);
        String fitted = OmarchyTheme.ellipsize(task.getName(), metrics, maxWidth);
        double lineWidth = Math.min(maxWidth, metrics.stringWidth(fitted) + 28.0);
        double centerX = box.x + box.w / 2.0;
        return new Underline(
                centerX - lineWidth * scale / 2.0,
                centerX + lineWidth * scale / 2.0,
                box.y + 23.0 * scale
        );
    }

    private void collectScopeArrows(
            ScopeKey scope,
            boolean rootScope,
            List<ArrowSpec> out
    ) {
        collectEntryArrows(scope, out);
        List<Task> scopeTasks = childrenByScope.getOrDefault(scope, List.of());
        if (scopeTasks.isEmpty()) {
            return;
        }
        List<TaskDependency> scopeDeps = depsByScope.getOrDefault(scope, List.of());
        double scopeGrid = scopeScale(scope);

        for (TaskDependency dep : scopeDeps) {
            Task from = tasks.get(dep.fromId());
            Task to = tasks.get(dep.toId());
            Box toBox = boxes.get(dep.toId());
            if (from == null || to == null || toBox == null) {
                continue;
            }
            Color color = dependencyColor(dep, from);
            if (rootScope) {
                double fromP = progressFor(from.getId());
                if (fromP > 0.5 && hasChildren(from.getId())) {
                    List<Task> tails = terminalSources(from, new HashSet<>());
                    boolean drew = false;
                    for (Task tail : tails) {
                        Box tailBox = boxes.get(tail.getId());
                        if (tailBox == null) {
                            continue;
                        }
                        out.add(new ArrowSpec(
                                tailBox.x + tailBox.w / 2.0, tailBox.y + tailBox.h,
                                toBox.x + toBox.w / 2.0, toBox.y,
                                tailBox.w / 2.0, toBox.w / 2.0,
                                ArrowStyle.THICK, color, 1.0,
                                1.0, from.getId(), to.getId(),
                                dep.optional() || dep.alternative(), dep.alternative(), to.getId(),
                                tail.getId()
                        ));
                        drew = true;
                    }
                    if (drew) {
                        continue;
                    }
                    Box fromBox = boxes.get(from.getId());
                    if (fromBox != null) {
                        out.add(new ArrowSpec(
                                fromBox.x + fromBox.w / 2.0,
                                fromBox.y + headerHeight(from) - 8.0 * taskScale(from.getId()),
                                toBox.x + toBox.w / 2.0, toBox.y,
                                fromBox.w / 2.0, toBox.w / 2.0,
                                ArrowStyle.THICK, color, 1.0,
                                1.0, from.getId(), to.getId(),
                                dep.optional() || dep.alternative(), dep.alternative(), to.getId(),
                                from.getId()
                        ));
                    }
                    continue;
                }
                Box fromBox = boxes.get(from.getId());
                if (fromBox == null) {
                    continue;
                }
                double startY = fromP > 0.5
                        ? fromBox.y + headerHeight(from) - 8.0 * taskScale(from.getId())
                        : fromBox.y + fromBox.h;
                out.add(new ArrowSpec(
                        fromBox.x + fromBox.w / 2.0, startY,
                        toBox.x + toBox.w / 2.0, toBox.y,
                        fromBox.w / 2.0, toBox.w / 2.0,
                        ArrowStyle.THICK, color, 1.0,
                        1.0, from.getId(), to.getId(),
                        dep.optional() || dep.alternative(), dep.alternative(), to.getId(),
                        from.getId()
                ));
            } else {
                Box fromBox = boxes.get(dep.fromId());
                if (fromBox == null) {
                    continue;
                }
                double parentP = 1.0;
                if (scope.parentId() != null) {
                    parentP = progressFor(scope.parentId());
                }
                out.add(new ArrowSpec(
                        fromBox.x + fromBox.w / 2.0, fromBox.y + fromBox.h,
                        toBox.x + toBox.w / 2.0, toBox.y,
                        fromBox.w / 2.0, toBox.w / 2.0,
                        ArrowStyle.THIN, dependencyColor(dep, from), parentP,
                        scopeGrid, from.getId(), to.getId(),
                        dep.optional() || dep.alternative(), dep.alternative(), to.getId(),
                        from.getId()
                ));
            }
        }

        for (Task task : scopeTasks) {
            if (hasChildren(task.getId())) {
                collectScopeArrows(ScopeKey.child(task.getId()), false, out);
            }
        }
    }

    private void collectEntryArrows(ScopeKey scope, List<ArrowSpec> out) {
        Long parentId = scope.parentId();
        if (parentId == null || entries.isEmpty()) {
            return;
        }
        Task parent = tasks.get(parentId);
        Underline underline = underlines.get(parentId);
        if (parent == null || underline == null) {
            return;
        }
        double ancestorFactor = exitVisibility(parent);
        double alpha = Math.max(0.0, Math.min(1.0,
                progressFor(parentId) * ancestorFactor));
        if (alpha <= 0.02) {
            return;
        }
        double sourceX = (underline.x1() + underline.x2()) / 2.0;
        for (TaskEntry entry : entries) {
            if (entry.parentId() != parentId) {
                continue;
            }
            Task target = tasks.get(entry.taskId());
            Box targetBox = boxes.get(entry.taskId());
            if (target == null || targetBox == null
                    || !Objects.equals(target.getParentId(), parentId)) {
                continue;
            }
            out.add(new ArrowSpec(
                    sourceX, underline.y(),
                    targetBox.x + targetBox.w / 2.0, targetBox.y,
                    0.0, targetBox.w / 2.0,
                    ArrowStyle.ENTRY, entryColor(), alpha,
                    taskScale(entry.taskId()),
                    parentId, entry.taskId(),
                    false, false, entry.taskId(), parentId
            ));
        }
    }

    private static Color entryColor() {
        return OmarchyTheme.mix(OmarchyTheme.THIN_ARROW, OmarchyTheme.ACCENT, 0.55f);
    }

    private double exitVisibility(Task task) {
        double factor = 1.0;
        Long parentId = task.getParentId();
        Set<Long> seen = new HashSet<>();
        while (parentId != null && seen.add(parentId)) {
            factor *= Math.max(0.0, Math.min(1.0, progressFor(parentId)));
            Task parent = tasks.get(parentId);
            parentId = parent == null ? null : parent.getParentId();
        }
        return factor;
    }

    /**
     * Возвращает последние задачи цепочки в поддереве. Если задача раскрыта и у неё есть
     * подзадачи, спускаемся к терминальным подзадачам (без исходящих зависимостей внутри
     * своей области), рекурсивно для раскрытых ответвлений. Если подзадачи не раскрыты
     * или их нет — возвращается сама задача. Так стрелка к следующей задаче идёт от
     * последней подзадачи, а при ветвлении — от всех последних.
     */
    private List<Task> terminalSources(Task task, Set<Long> visiting) {
        List<Task> result = new ArrayList<>();
        if (task == null || !visiting.add(task.getId())) {
            return result;
        }
        boolean expanded = progressFor(task.getId()) > 0.5;
        if (expanded && hasChildren(task.getId())) {
            ScopeKey childScope = ScopeKey.child(task.getId());
            List<Task> terminals = terminalTasks(childScope);
            if (!terminals.isEmpty()) {
                for (Task terminal : terminals) {
                    List<Task> nested = terminalSources(terminal, visiting);
                    if (!nested.isEmpty()) {
                        result.addAll(nested);
                    } else {
                        result.add(terminal);
                    }
                }
                visiting.remove(task.getId());
                return result;
            }
        }
        result.add(task);
        visiting.remove(task.getId());
        return result;
    }

    private List<Task> terminalTasks(ScopeKey scope) {
        List<Task> scopeTasks = childrenByScope.getOrDefault(scope, List.of());
        Set<Long> outgoing = new HashSet<>();
        for (TaskDependency dep : depsByScope.getOrDefault(scope, List.of())) {
            outgoing.add(dep.fromId());
        }
        List<Task> result = new ArrayList<>();
        for (Task task : scopeTasks) {
            if (!outgoing.contains(task.getId())) {
                result.add(task);
            }
        }
        if (result.isEmpty()) {
            // Старая БД с циклом: не оставляем задачу без завершающей стрелки.
            result.addAll(scopeTasks);
        }
        return result;
    }

    static Color pendingDependencyColor() {
        return OmarchyTheme.mix(OmarchyTheme.COMPLETION_ARROW, OmarchyTheme.RED, 0.65f);
    }

    static Color pendingCompletionColor() {
        return OmarchyTheme.mix(OmarchyTheme.COMPLETION_ARROW, OmarchyTheme.RED, 0.55f);
    }

    private Color structureColor(Task task) {
        // Структурная стрелка к вложенной задаче становится зелёной только когда
        // вся её ветка (включая более глубокие подзадачи) эффективно завершена.
        return completedIds.contains(task.getId()) ? OmarchyTheme.GREEN : OmarchyTheme.THIN_ARROW;
    }

    private GateState gateState(long taskId) {
        int requiredDone = 0;
        int requiredTotal = 0;
        int alternativeDone = 0;
        int alternativeTotal = 0;
        for (TaskDependency dependency : dependencies) {
            if (dependency.toId() != taskId) {
                continue;
            }
            if (dependency.required()) {
                requiredTotal++;
                if (completedIds.contains(dependency.fromId())) {
                    requiredDone++;
                }
            } else if (dependency.alternative()) {
                alternativeTotal++;
                if (completedIds.contains(dependency.fromId())) {
                    alternativeDone++;
                }
            }
        }
        return new GateState(requiredDone, requiredTotal, alternativeDone, alternativeTotal);
    }

    private Color dependencyColor(TaskDependency dependency, Task from) {
        // Цвет каждой входящей стрелки показывает состояние именно её источника:
        // зелёный — источник эффективно выполнен (сам и все вложенные подзадачи),
        // красноватый — ещё не выполнен. Для ИЛИ-группы отдельная стрелка не
        // зеленеет «за компанию»: выполненные и невыполненные ветки различимы,
        // а состояние всего условия показывает бейдж «И ... · ИЛИ ...» на цели.
        if (completedIds.contains(from.getId())) {
            return OmarchyTheme.GREEN;
        }
        if (dependency.optional()) {
            return OmarchyTheme.mix(OmarchyTheme.THIN_ARROW, OmarchyTheme.BLUE, 0.35f);
        }
        return pendingDependencyColor();
    }

    /**
     * Разводит начала нескольких стрелок, выходящих из одной карточки (или из одной
     * линии под заголовком родителя), с небольшим шагом. Так параллельные связи не
     * сливаются в одну линию у источника.
     */
    private void spreadSourcePorts(List<ArrowSpec> list) {
        Map<String, List<Integer>> bySource = new LinkedHashMap<>();
        for (int i = 0; i < list.size(); i++) {
            ArrowSpec arrow = list.get(i);
            Long sourceId = arrow.sourceTaskId();
            if (sourceId != null) {
                String key = (arrow.style() == ArrowStyle.ENTRY ? "E:" : "D:") + sourceId;
                bySource.computeIfAbsent(key, ignored -> new ArrayList<>()).add(i);
            }
        }
        for (Map.Entry<String, List<Integer>> entry : bySource.entrySet()) {
            List<Integer> indices = entry.getValue();
            int count = indices.size();
            if (count <= 1) {
                continue;
            }
            ArrowSpec sample = list.get(indices.get(0));
            Long sourceId = sample.sourceTaskId();
            if (sourceId == null) {
                continue;
            }
            indices.sort((left, right) -> {
                ArrowSpec a = list.get(left);
                ArrowSpec b = list.get(right);
                int cmp = Double.compare(a.x2(), b.x2());
                if (cmp != 0) {
                    return cmp;
                }
                cmp = Double.compare(a.y2(), b.y2());
                if (cmp != 0) {
                    return cmp;
                }
                return Long.compare(
                        a.dependencyToId() == null ? 0L : a.dependencyToId(),
                        b.dependencyToId() == null ? 0L : b.dependencyToId()
                );
            });
            double centerX;
            double availableWidth;
            double scale = taskScale(sourceId);
            if (sample.style() == ArrowStyle.ENTRY) {
                Underline underline = underlines.get(sourceId);
                if (underline == null) {
                    continue;
                }
                centerX = (underline.x1() + underline.x2()) / 2.0;
                availableWidth = Math.max(0.0, underline.x2() - underline.x1());
            } else {
                Box box = boxes.get(sourceId);
                if (box == null) {
                    continue;
                }
                centerX = box.x + box.w / 2.0;
                availableWidth = Math.min(box.w, CARD_W * scale);
            }
            double spacing = ARROW_PORT_SPACING * scale;
            double maxSpan = availableWidth * (sample.style() == ArrowStyle.ENTRY ? 0.72 : 0.62);
            if (spacing * (count - 1) > maxSpan) {
                spacing = maxSpan / (count - 1);
            }
            for (int k = 0; k < count; k++) {
                double offset = (k - (count - 1) / 2.0) * spacing;
                int index = indices.get(k);
                ArrowSpec old = list.get(index);
                list.set(index, old.withStart(centerX + offset));
            }
        }
    }

    /**
     * Разводит наконечники нескольких стрелок, входящих в одну карточку, по её верхней
     * грани. Иначе в сходящемся графе (несколько путей к одной задаче) стрелки полностью
     * накладываются друг на друга и выглядят как одна.
     */
    private void spreadTargetPorts(List<ArrowSpec> list) {
        Map<Long, List<Integer>> byTarget = new LinkedHashMap<>();
        for (int i = 0; i < list.size(); i++) {
            Long targetId = list.get(i).targetTaskId();
            if (targetId != null) {
                byTarget.computeIfAbsent(targetId, key -> new ArrayList<>()).add(i);
            }
        }
        for (Map.Entry<Long, List<Integer>> entry : byTarget.entrySet()) {
            List<Integer> indices = entry.getValue();
            int count = indices.size();
            if (count <= 1) {
                continue;
            }
            Box box = boxes.get(entry.getKey());
            if (box == null) {
                continue;
            }
            // Порты разводятся в порядке слева направо по источнику, чтобы входящие
            // стрелки не перекрещивались перед целью из-за порядка ID в базе.
            indices.sort((left, right) -> {
                ArrowSpec a = list.get(left);
                ArrowSpec b = list.get(right);
                int cmp = Double.compare(a.x1(), b.x1());
                if (cmp != 0) {
                    return cmp;
                }
                cmp = Double.compare(a.y1(), b.y1());
                if (cmp != 0) {
                    return cmp;
                }
                return Long.compare(
                        a.dependencyFromId() == null ? 0L : a.dependencyFromId(),
                        b.dependencyFromId() == null ? 0L : b.dependencyFromId()
                );
            });
            double scale = taskScale(entry.getKey());
            double spacing = ARROW_PORT_SPACING * scale;
            double maxSpan = box.w * 0.62;
            if (spacing * (count - 1) > maxSpan) {
                spacing = maxSpan / (count - 1);
            }
            double centerX = box.x + box.w / 2.0;
            for (int k = 0; k < count; k++) {
                double offset = (k - (count - 1) / 2.0) * spacing;
                int index = indices.get(k);
                ArrowSpec old = list.get(index);
                list.set(index, old.withEnd(centerX + offset, old.y2()));
            }
        }
    }

    // ---------------------------------------------------------------- отрисовка

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (!viewInitialized && getWidth() > 0 && getHeight() > 0) {
            applyInitialView();
        }
        ensureLayout();
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setColor(OmarchyTheme.BG);
        g2.fillRect(0, 0, getWidth(), getHeight());
        drawGrid(g2);

        LocalDateTime now = LocalDateTime.now();
        Graphics2D world = (Graphics2D) g2.create();
        world.translate(panX, panY);
        world.scale(zoom, zoom);
        for (TaskTree tree : trees.values()) {
            drawTreeStart(world, tree);
        }
        for (TaskTree tree : trees.values()) {
            drawScopeTasks(world, ScopeKey.root(tree.id()), 1.0, now);
        }
        drawArrowSpecs(world);
        drawLinkPreview(world);
        drawArrowRetargetPreview(world);
        world.dispose();

        drawBottomArrows(g2);
        drawZoomBadge(g2);
        g2.dispose();
    }

    /** Экранные координаты начал толстых стрелок, вычисленные при последней раскладке. */
    List<Point2D.Double> lastCompletionArrowStarts() {
        return lastCompletionArrowStarts;
    }

    /** Экранные точки начала стрелок конкретной логической зависимости (для тестов). */
    List<Point2D.Double> dependencyArrowStartsScreen(Long fromId, Long toId) {
        ensureLayout();
        List<Point2D.Double> result = new ArrayList<>();
        for (ArrowSpec arrow : arrows) {
            if (Objects.equals(fromId, arrow.dependencyFromId())
                    && Objects.equals(toId, arrow.dependencyToId())) {
                result.add(new Point2D.Double(
                        arrow.x1() * zoom + panX,
                        arrow.y1() * zoom + panY
                ));
            }
        }
        return List.copyOf(result);
    }

    /** Экранные точки наконечников стрелок конкретной логической зависимости (для тестов). */
    List<Point2D.Double> dependencyArrowEndsScreen(Long fromId, Long toId) {
        ensureLayout();
        List<Point2D.Double> result = new ArrayList<>();
        for (ArrowSpec arrow : arrows) {
            if (Objects.equals(fromId, arrow.dependencyFromId())
                    && Objects.equals(toId, arrow.dependencyToId())) {
                List<Point2D.Double> route = routeArrow(arrow, screenUnit());
                Point2D.Double end = route.get(route.size() - 1);
                result.add(new Point2D.Double(end.x * zoom + panX, end.y * zoom + panY));
            }
        }
        return List.copyOf(result);
    }

    /** Экранные точки начала входных линий от заголовка родителя (для тестов). */
    List<Point2D.Double> entryArrowStartsScreen(Long parentId, Long taskId) {
        ensureLayout();
        List<Point2D.Double> result = new ArrayList<>();
        for (ArrowSpec arrow : arrows) {
            if (arrow.style() == ArrowStyle.ENTRY
                    && Objects.equals(parentId, arrow.dependencyFromId())
                    && Objects.equals(taskId, arrow.dependencyToId())) {
                result.add(new Point2D.Double(
                        arrow.x1() * zoom + panX,
                        arrow.y1() * zoom + panY
                ));
            }
        }
        return List.copyOf(result);
    }

    /** Экранный маршрут стрелки конкретной логической зависимости (для тестов). */
    List<Point2D.Double> dependencyArrowRouteScreen(Long fromId, Long toId) {
        ensureLayout();
        for (ArrowSpec arrow : arrows) {
            if (Objects.equals(fromId, arrow.dependencyFromId())
                    && Objects.equals(toId, arrow.dependencyToId())) {
                List<Point2D.Double> route = routeArrow(arrow, screenUnit());
                List<Point2D.Double> result = new ArrayList<>();
                for (Point2D.Double point : route) {
                    result.add(new Point2D.Double(point.x * zoom + panX, point.y * zoom + panY));
                }
                return List.copyOf(result);
            }
        }
        return List.of();
    }

    /** Признак пунктирного/штрихпунктирного начертания стрелок зависимости (для тестов). */
    boolean dependencyArrowDashed(Long fromId, Long toId) {
        ensureLayout();
        for (ArrowSpec arrow : arrows) {
            if (Objects.equals(fromId, arrow.dependencyFromId())
                    && Objects.equals(toId, arrow.dependencyToId())) {
                return arrow.dashed();
            }
        }
        return false;
    }

    /** Признак штрихпунктирного начертания альтернативной (ИЛИ) связи (для тестов). */
    boolean dependencyArrowDashDot(Long fromId, Long toId) {
        ensureLayout();
        for (ArrowSpec arrow : arrows) {
            if (Objects.equals(fromId, arrow.dependencyFromId())
                    && Objects.equals(toId, arrow.dependencyToId())) {
                return arrow.dashDot();
            }
        }
        return false;
    }

    /** Цвет стрелки конкретной логической зависимости (для тестов). */
    Color dependencyArrowColor(Long fromId, Long toId) {
        ensureLayout();
        for (ArrowSpec arrow : arrows) {
            if (Objects.equals(fromId, arrow.dependencyFromId())
                    && Objects.equals(toId, arrow.dependencyToId())) {
                return arrow.color();
            }
        }
        return null;
    }

    /** Цвета нижних стрелок завершения в порядке их отрисовки (для тестов). */
    List<Color> bottomArrowColors() {
        ensureLayout();
        List<Color> colors = new ArrayList<>();
        for (BottomArrow arrow : bottomArrows) {
            colors.add(arrow.completed()
                    ? OmarchyTheme.GREEN
                    : pendingCompletionColor());
        }
        return List.copyOf(colors);
    }

    /** Текст бейджа AND/OR-сходимости задачи или null, если сходимости нет (для тестов). */
    String gateBadgeText(Long taskId) {
        GateState state = gateState(taskId);
        return state.visible() ? state.text() : null;
    }

    /** Выполнено ли условие AND/OR-сходимости задачи (для тестов). */
    boolean gateSatisfied(Long taskId) {
        return gateState(taskId).satisfied();
    }

    /** Экранный центр чекбокса быстрого выполнения карточки (для тестов). */
    Point2D.Double checkboxCenterScreen(long taskId) {
        ensureLayout();
        Box box = boxes.get(taskId);
        if (box == null || progressFor(taskId) > 0.25) {
            return null;
        }
        double scale = taskScale(taskId);
        double cardLeft = box.x + (box.w - CARD_W * scale) / 2.0;
        double worldX = cardLeft + 19.5 * scale;
        double worldY = box.y + 40.0 * scale;
        return new Point2D.Double(worldX * zoom + panX, worldY * zoom + panY);
    }

    /** Цвет структурной стрелки к указанной задаче (для тестов). */
    Color structureArrowColor(Long childId) {
        ensureLayout();
        for (ArrowSpec arrow : arrows) {
            if (arrow.style() == ArrowStyle.THIN
                    && arrow.dependencyFromId() == null
                    && Objects.equals(childId, arrow.targetTaskId())) {
                return arrow.color();
            }
        }
        return null;
    }

    /** Экранные полилинии маршрутов конкретной логической зависимости (для тестов). */
    List<List<Point2D.Double>> dependencyRoutesScreen(Long fromId, Long toId) {
        ensureLayout();
        List<List<Point2D.Double>> result = new ArrayList<>();
        for (ArrowSpec arrow : arrows) {
            if (Objects.equals(fromId, arrow.dependencyFromId())
                    && Objects.equals(toId, arrow.dependencyToId())) {
                List<Point2D.Double> route = new ArrayList<>();
                for (Point2D.Double point : routeArrow(arrow, screenUnit())) {
                    route.add(new Point2D.Double(point.x * zoom + panX, point.y * zoom + panY));
                }
                result.add(List.copyOf(route));
            }
        }
        return List.copyOf(result);
    }

    private void applyInitialView() {
        viewInitialized = true;
        if (mainTreeId != null && trees.containsKey(mainTreeId)) {
            fitTreeInView(mainTreeId);
        } else {
            zoom = DEFAULT_ZOOM;
            panX = getWidth() / 2.0;
            panY = 72.0;
            snapAnimationsInternal();
            rebuildLayout();
        }
    }

    private void drawGrid(Graphics2D g2) {
        double spacing = 52.0 * zoom;
        if (spacing < 20.0) {
            double factor = Math.ceil(20.0 / spacing);
            spacing *= factor;
        }
        double offsetX = ((panX % spacing) + spacing) % spacing;
        double offsetY = ((panY % spacing) + spacing) % spacing;
        g2.setColor(OmarchyTheme.alpha(OmarchyTheme.GRID, 125));
        for (double x = offsetX; x < getWidth(); x += spacing) {
            for (double y = offsetY; y < getHeight(); y += spacing) {
                g2.fill(new Rectangle2D.Double(x, y, 1.0, 1.0));
            }
        }
    }

    private void drawTreeStart(Graphics2D g2, TaskTree tree) {
        double x = tree.x() - START_W / 2.0;
        double y = tree.y();
        RoundRectangle2D.Double shape = new RoundRectangle2D.Double(x, y, START_W, START_H, 14, 14);
        g2.setColor(OmarchyTheme.START_FILL);
        g2.fill(shape);
        g2.setColor(OmarchyTheme.alpha(OmarchyTheme.START_GLOW, 175));
        g2.setStroke(new BasicStroke(1.3f));
        g2.draw(shape);

        String label = tree.main() ? TaskTree.MAIN_NAME : tree.name();
        g2.setFont(OmarchyTheme.sans(Font.BOLD, 19));
        FontMetrics metrics = g2.getFontMetrics();
        String fitted = OmarchyTheme.ellipsize(label, metrics, (int) START_W - 34);
        g2.setColor(OmarchyTheme.TEXT);
        int textX = (int) Math.round(x + (START_W - metrics.stringWidth(fitted)) / 2.0);
        int textY = (int) Math.round(y + START_H / 2.0 + (metrics.getAscent() - metrics.getDescent()) / 2.0);
        g2.drawString(fitted, textX, textY);

        boolean empty = childrenByScope.getOrDefault(ScopeKey.root(tree.id()), List.of()).isEmpty();
        if (empty) {
            String hint = "двойной клик — добавить задачу";
            g2.setFont(OmarchyTheme.sans(Font.PLAIN, 11));
            FontMetrics hintMetrics = g2.getFontMetrics();
            g2.setColor(OmarchyTheme.TEXT_FAINT);
            g2.drawString(hint,
                    (int) Math.round(x + (START_W - hintMetrics.stringWidth(hint)) / 2.0),
                    (int) Math.round(y + START_H + 36));
        }
    }

    private void drawScopeTasks(Graphics2D g2, ScopeKey scope, double alphaFactor, LocalDateTime now) {
        for (Task task : childrenByScope.getOrDefault(scope, List.of())) {
            drawTaskRecursive(g2, task, alphaFactor, now);
        }
    }

    private void drawTaskRecursive(Graphics2D g2, Task task, double alphaFactor, LocalDateTime now) {
        Box box = boxes.get(task.getId());
        if (box == null || alphaFactor <= 0.02) {
            return;
        }
        double p = progressFor(task.getId());
        double cardAlpha = Math.max(0.0, 1.0 - p) * alphaFactor;
        if (cardAlpha > 0.02) {
            drawCard(g2, task, box, cardAlpha, now);
        }
        if (p > 0.02) {
            drawExpandedTask(g2, task, box, p * alphaFactor, now);
            for (Task child : childrenByScope.getOrDefault(ScopeKey.child(task.getId()), List.of())) {
                drawTaskRecursive(g2, child, p * alphaFactor, now);
            }
        }
    }

    private void drawCard(Graphics2D g2, Task task, Box box, double alpha, LocalDateTime now) {
        double scale = taskScale(task.getId());
        Graphics2D card = (Graphics2D) g2.create();
        card.translate(box.x + (box.w - CARD_W * scale) / 2.0, box.y);
        card.scale(scale, scale);
        double x = 0.0;
        double y = 0.0;
        boolean selected = task.getId().equals(selectedTaskId);
        boolean hovered = isLinkHighlighted(task.getId());
        boolean blocked = blockedIds.contains(task.getId());
        boolean overdue = isOverdue(task, now);
        boolean portActive = Objects.equals(task.getId(), hoveredPortTaskId)
                || (Objects.equals(task.getId(), linkingFromId) && !linkingFromEntry);

        Shape shape = new RoundRectangle2D.Double(x, y, CARD_W, CARD_H, CARD_RADIUS, CARD_RADIUS);
        Color fill = taskFill(task, overdue);
        if (hovered) {
            fill = OmarchyTheme.mix(fill, OmarchyTheme.ACCENT, 0.16f);
        }
        card.setColor(OmarchyTheme.alpha(fill, (int) Math.round(255 * alpha)));
        card.fill(shape);
        if (portActive) {
            Shape oldClip = card.getClip();
            card.clip(shape);
            card.setColor(OmarchyTheme.alpha(
                    OmarchyTheme.mix(fill, OmarchyTheme.ACCENT, 0.24f),
                    (int) Math.round(255 * alpha)));
            card.fill(new Rectangle2D.Double(x, y + CARD_H - BOTTOM_DRAG_ZONE,
                    CARD_W, BOTTOM_DRAG_ZONE));
            card.setClip(oldClip);
        }

        Color border = selected || hovered ? OmarchyTheme.ACCENT
                : blocked ? OmarchyTheme.RED : OmarchyTheme.BORDER;
        card.setColor(OmarchyTheme.alpha(border, (int) Math.round((selected || hovered ? 255 : 210) * alpha)));
        card.setStroke(new BasicStroke(selected || hovered ? 1.8f : 1.0f));
        card.draw(shape);

        Color statusColor = OmarchyTheme.statusColor(task.getStatus());
        if (overdue && task.getStatus() != TaskStatus.DONE && task.getStatus() != TaskStatus.CANCELLED) {
            statusColor = OmarchyTheme.ORANGE;
        }
        String statusText = OmarchyTheme.statusLabel(task.getStatus());
        card.setFont(OmarchyTheme.mono(Font.BOLD, 8));
        FontMetrics statusMetrics = card.getFontMetrics();
        int statusWidth = statusMetrics.stringWidth(statusText);
        card.setColor(OmarchyTheme.alpha(statusColor, (int) Math.round(255 * alpha)));
        card.drawString(statusText,
                (int) Math.round(x + CARD_W - 13 - statusWidth),
                (int) Math.round(y + 21));

        card.setFont(OmarchyTheme.sans(Font.BOLD, 13));
        FontMetrics titleMetrics = card.getFontMetrics();
        int titleMax = (int) Math.max(24, CARD_W - 26 - statusWidth - 14);
        String title = OmarchyTheme.ellipsize(task.getName(), titleMetrics, titleMax);
        card.setColor(OmarchyTheme.alpha(OmarchyTheme.TEXT, (int) Math.round(255 * alpha)));
        card.drawString(title, (int) Math.round(x + 13), (int) Math.round(y + 23));

        // Быстрая отметка выполнения: квадрат-чекбокс в левом нижнем углу карточки.
        // У родителя с подзадачами он неактивен: такая задача завершается автоматически.
        boolean parentWithChildren = hasChildren(task.getId());
        boolean done = task.getStatus() == TaskStatus.DONE;
        double cbX = x + 12.0;
        double cbY = y + 33.0;
        double cbSize = 15.0;
        Shape checkbox = new RoundRectangle2D.Double(cbX, cbY, cbSize, cbSize, 4, 4);
        Color checkboxColor;
        if (done) {
            checkboxColor = OmarchyTheme.GREEN;
            card.setColor(OmarchyTheme.alpha(checkboxColor, (int) Math.round(255 * alpha)));
            card.fill(checkbox);
        } else if (task.getStatus() == TaskStatus.CANCELLED) {
            checkboxColor = OmarchyTheme.TEXT_FAINT;
            card.setColor(OmarchyTheme.alpha(checkboxColor, (int) Math.round(180 * alpha)));
            card.setStroke(new BasicStroke(1.2f));
            card.draw(checkbox);
            card.draw(new Line2D.Double(cbX + 4.0, cbY + cbSize - 4.0, cbX + cbSize - 4.0, cbY + 4.0));
        } else if (parentWithChildren) {
            checkboxColor = OmarchyTheme.TEXT_FAINT;
            card.setColor(OmarchyTheme.alpha(checkboxColor, (int) Math.round(150 * alpha)));
            card.setStroke(new BasicStroke(1.1f));
            card.draw(checkbox);
            card.draw(new Line2D.Double(cbX + 4.0, cbY + cbSize / 2.0, cbX + cbSize - 4.0, cbY + cbSize / 2.0));
        } else {
            checkboxColor = OmarchyTheme.TEXT_DIM;
            card.setColor(OmarchyTheme.alpha(checkboxColor, (int) Math.round(220 * alpha)));
            card.setStroke(new BasicStroke(1.3f));
            card.draw(checkbox);
        }
        if (done) {
            Path2D.Double check = new Path2D.Double();
            check.moveTo(cbX + 3.4, cbY + 7.8);
            check.lineTo(cbX + 6.4, cbY + 10.6);
            check.lineTo(cbX + 11.8, cbY + 4.4);
            card.setColor(OmarchyTheme.alpha(OmarchyTheme.BG_DEEP, (int) Math.round(255 * alpha)));
            card.setStroke(new BasicStroke(1.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            card.draw(check);
        }

        boolean ready = readyIds.contains(task.getId());
        if (ready) {
            card.setColor(OmarchyTheme.alpha(OmarchyTheme.GREEN, (int) Math.round(255 * alpha)));
            card.fillOval((int) Math.round(x + 34), (int) Math.round(y + 38), 5, 5);
        }

        // Бейдж условного оператора (AND/OR-сходимости) в правом нижнем углу:
        // показывает, сколько входящих условий уже выполнено и выполнено ли условие целиком.
        GateState gate = gateState(task.getId());
        double gateLeft = CARD_W - 10.0;
        Color gateColor = null;
        if (gate.visible()) {
            String gateText = gate.text();
            card.setFont(OmarchyTheme.mono(Font.BOLD, 8));
            FontMetrics gateMetrics = card.getFontMetrics();
            int gateWidth = gateMetrics.stringWidth(gateText) + 10;
            double chipX = CARD_W - 10.0 - gateWidth;
            double chipY = y + 31.0;
            double chipH = 14.0;
            gateColor = gate.satisfied() ? OmarchyTheme.GREEN : pendingDependencyColor();
            card.setColor(OmarchyTheme.alpha(OmarchyTheme.mix(fill, gateColor, 0.22f), (int) Math.round(255 * alpha)));
            card.fill(new RoundRectangle2D.Double(chipX, chipY, gateWidth, chipH, 7, 7));
            card.setColor(OmarchyTheme.alpha(gateColor, (int) Math.round(230 * alpha)));
            card.setStroke(new BasicStroke(0.9f));
            card.draw(new RoundRectangle2D.Double(chipX, chipY, gateWidth, chipH, 7, 7));
            card.setColor(OmarchyTheme.alpha(gateColor, (int) Math.round(255 * alpha)));
            card.drawString(gateText, (int) Math.round(chipX + 5.0), (int) Math.round(chipY + 10.2));
            gateLeft = chipX;
        }

        if (task.getTag() != null && task.getTag().getName() != null && !task.getTag().getName().isBlank()) {
            Color tagColor = OmarchyTheme.parseHex(task.getTag().getColorHex(), OmarchyTheme.TEXT_FAINT);
            int tagDotX = ready ? 45 : 34;
            card.setColor(OmarchyTheme.alpha(tagColor, (int) Math.round(220 * alpha)));
            card.fillOval((int) Math.round(x + tagDotX), (int) Math.round(y + 38), 5, 5);
            card.setFont(OmarchyTheme.sans(Font.PLAIN, 9));
            FontMetrics tagMetrics = card.getFontMetrics();
            int tagTextX = ready ? 55 : 44;
            int tagMax = (int) Math.max(0, gateLeft - 6 - (x + tagTextX));
            if (tagMax >= 18) {
                String tagName = OmarchyTheme.ellipsize(task.getTag().getName(), tagMetrics, tagMax);
                card.setColor(OmarchyTheme.alpha(OmarchyTheme.TEXT_FAINT, (int) Math.round(255 * alpha)));
                card.drawString(tagName,
                        (int) Math.round(x + tagTextX),
                        (int) Math.round(y + 42));
            }
        }

        Color handleColor = portActive ? OmarchyTheme.ACCENT : OmarchyTheme.BORDER;
        card.setColor(OmarchyTheme.alpha(handleColor, (int) Math.round((portActive ? 235 : 175) * alpha)));
        card.setStroke(new BasicStroke(1.0f));
        double footerLineY = y + CARD_H - 10.5;
        card.draw(new Line2D.Double(x + 11.0, footerLineY, x + CARD_W - 11.0, footerLineY));
        card.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        double gripY = y + CARD_H - 5.5;
        card.draw(new Line2D.Double(x + CARD_W / 2.0 - 8.0, gripY, x + CARD_W / 2.0 + 8.0, gripY));
        card.dispose();
    }

    private void drawExpandedTask(Graphics2D g2, Task task, Box box, double alpha, LocalDateTime now) {
        double scale = taskScale(task.getId());
        Graphics2D expanded = (Graphics2D) g2.create();
        expanded.translate(box.x, box.y);
        expanded.scale(scale, scale);
        double localWidth = Math.max(CARD_W, box.w / scale);
        double anchorX = localWidth / 2.0;
        double y = 0.0;
        boolean selected = task.getId().equals(selectedTaskId);
        boolean highlighted = isLinkHighlighted(task.getId());
        boolean entryActive = Objects.equals(task.getId(), hoveredEntryParentId)
                || (Objects.equals(task.getId(), linkingFromId) && linkingFromEntry)
                || (Objects.equals(task.getId(), retargetFromId) && retargetEntry);
        boolean blocked = blockedIds.contains(task.getId());
        String title = task.getName();

        expanded.setFont(OmarchyTheme.sans(Font.BOLD, 14));
        FontMetrics titleMetrics = expanded.getFontMetrics();
        int maxWidth = (int) Math.max(80, Math.min(localWidth - 8.0, 620.0));
        String fitted = OmarchyTheme.ellipsize(title, titleMetrics, maxWidth);
        expanded.setColor(OmarchyTheme.alpha(
                selected || highlighted || entryActive ? OmarchyTheme.ACCENT : OmarchyTheme.TEXT,
                (int) Math.round(255 * alpha)
        ));
        expanded.drawString(fitted,
                (int) Math.round(anchorX - titleMetrics.stringWidth(fitted) / 2.0),
                (int) Math.round(y + 17));

        Color underlineColor = blocked ? OmarchyTheme.RED
                : entryActive ? OmarchyTheme.ACCENT
                : OmarchyTheme.BORDER_SOFT;
        expanded.setColor(OmarchyTheme.alpha(underlineColor, (int) Math.round((entryActive ? 255 : 185) * alpha)));
        expanded.setStroke(new BasicStroke(entryActive ? 1.8f : 1.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        double lineW = Math.min(maxWidth, titleMetrics.stringWidth(fitted) + 28.0);
        double lineY = y + 23.0;
        expanded.draw(new Line2D.Double(anchorX - lineW / 2.0, lineY, anchorX + lineW / 2.0, lineY));
        if (entryActive) {
            expanded.setColor(OmarchyTheme.alpha(OmarchyTheme.ACCENT, (int) Math.round(255 * alpha)));
            double dot = 2.6;
            expanded.fill(new Ellipse2D.Double(anchorX - dot, lineY - dot, dot * 2.0, dot * 2.0));
        }

        if (hasDescription(task)) {
            expanded.setFont(OmarchyTheme.sans(Font.PLAIN, 10));
            FontMetrics descMetrics = expanded.getFontMetrics();
            String desc = task.getDescription().replace('\r', ' ').replace('\n', ' ').trim();
            String fittedDesc = OmarchyTheme.ellipsize(desc, descMetrics, maxWidth);
            expanded.setColor(OmarchyTheme.alpha(OmarchyTheme.TEXT_DIM, (int) Math.round(230 * alpha)));
            expanded.drawString(fittedDesc,
                    (int) Math.round(anchorX - descMetrics.stringWidth(fittedDesc) / 2.0),
                    (int) Math.round(y + 38));
        }
        expanded.dispose();
    }

    private boolean isLinkHighlighted(Long taskId) {
        return taskId != null && (taskId.equals(hoveredLinkTargetId)
                || taskId.equals(retargetTargetId)
                || taskId.equals(hoveredTaskId));
    }

    private Color taskFill(Task task, boolean overdue) {
        Color fill = switch (task.getStatus()) {
            case TODO -> OmarchyTheme.SURFACE_2;
            case IN_PROGRESS -> OmarchyTheme.mix(OmarchyTheme.SURFACE_2, OmarchyTheme.CYAN, 0.10f);
            case DONE -> OmarchyTheme.mix(OmarchyTheme.SURFACE_2, OmarchyTheme.GREEN, 0.10f);
            case CANCELLED -> OmarchyTheme.mix(OmarchyTheme.SURFACE_2, OmarchyTheme.BG_DEEP, 0.25f);
        };
        if (overdue) {
            fill = OmarchyTheme.mix(fill, OmarchyTheme.ORANGE, 0.12f);
        }
        return fill;
    }

    private boolean isOverdue(Task task, LocalDateTime now) {
        return task.getTargetTime() != null
                && task.getTargetTime().isBefore(now)
                && task.getStatus() != TaskStatus.DONE
                && task.getStatus() != TaskStatus.CANCELLED;
    }

    private void drawArrowSpecs(Graphics2D g2) {
        double unit = screenUnit();
        for (ArrowSpec arrow : arrows) {
            double alpha = Math.max(0.0, Math.min(1.0, arrow.alpha()));
            if (alpha <= 0.02) {
                continue;
            }
            boolean retargeting = matchesDependency(arrow, retargetFromId, retargetOldToId);
            boolean hovered = matchesDependency(arrow, hoveredArrowFromId, hoveredArrowToId);
            double drawAlpha = retargeting ? alpha * 0.25 : alpha;
            Color base = hovered
                    ? OmarchyTheme.mix(arrow.color(), OmarchyTheme.CYAN, 0.55f)
                    : arrow.color();
            Color color = OmarchyTheme.alpha(base, (int) Math.round(230 * drawAlpha));
            boolean thick = arrow.style() == ArrowStyle.THICK;
            boolean entryArrow = arrow.style() == ArrowStyle.ENTRY;
            double extra = hovered && !retargeting ? 0.9 : 0.0;
            double baseWidth = thick ? ARROW_THICK_PX : entryArrow ? 1.65 : ARROW_THIN_PX;
            float strokeWidth = (float) ((baseWidth + extra) * unit);
            double baseHead = thick ? ARROW_THICK_HEAD_PX : entryArrow ? 8.5 : ARROW_THIN_HEAD_PX;
            double headSize = baseHead * unit;
            List<Point2D.Double> points = routeArrow(arrow, unit);
            Path2D path = roundedPath(points, ARROW_CORNER_PX * unit);
            g2.setColor(color);
            if (arrow.dashDot()) {
                // Альтернативная связь (ИЛИ): штрихпунктир, чтобы отличать её от
                // необязательной (пунктир) и обязательной (сплошная) связей.
                float dash = (float) (8.0 * unit);
                float gap = (float) (4.0 * unit);
                float dot = (float) (2.0 * unit);
                g2.setStroke(new BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                        10f, new float[]{dash, gap, dot, gap}, 0f));
            } else if (arrow.dashed()) {
                // Необязательная связь: пунктир (зелёный после выполнения источника,
                // приглушённо-синий пока источник не завершён).
                float dash = (float) (7.0 * unit);
                float gap = (float) (5.0 * unit);
                g2.setStroke(new BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                        10f, new float[]{dash, gap}, 0f));
            } else {
                g2.setStroke(new BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            }
            g2.draw(path);
            Point2D.Double end = points.get(points.size() - 1);
            Point2D.Double prev = points.get(points.size() - 2);
            // Наконечник всегда сплошной: пунктир заканчивается строго у острия стрелки.
            drawArrowHead(g2, prev.x, prev.y, end.x, end.y, color, headSize, drawAlpha);
            if (hovered && !retargeting) {
                RouteHandle routeHandle = routeMidpoint(points);
                if (routeHandle != null) {
                    drawRouteHandle(g2, routeHandle, base, unit);
                }
                drawArrowHandle(g2, end.x, end.y, base, unit);
            }
        }
    }

    private double screenUnit() {
        return 1.0 / Math.max(1e-6, zoom);
    }

    private static boolean matchesDependency(ArrowSpec arrow, Long fromId, Long toId) {
        return fromId != null && toId != null
                && fromId.equals(arrow.dependencyFromId())
                && toId.equals(arrow.dependencyToId());
    }

    private List<Point2D.Double> routeArrow(ArrowSpec arrow, double unit) {
        double x1 = arrow.x1();
        double y1 = arrow.y1();
        double x2 = arrow.x2();
        double y2 = arrow.y2();
        double gridScale = arrow.gridScale() > 1e-9 ? arrow.gridScale() : 1.0;
        double gridX = SNAP_GRID_X * gridScale;
        double gridY = SNAP_GRID_Y * gridScale;
        LinkKey key = routeKey(arrow);
        List<Point2D.Double> manualOffsets = key == null ? null : manualArrowRoutes.get(key);
        if (manualOffsets != null && !manualOffsets.isEmpty()) {
            List<Point2D.Double> manualRaw = new ArrayList<>();
            manualRaw.add(new Point2D.Double(x1, y1));
            for (Point2D.Double offset : manualOffsets) {
                manualRaw.add(new Point2D.Double(x1 + offset.x, y1 + offset.y));
            }
            manualRaw.add(new Point2D.Double(x2, y2));
            List<Point2D.Double> manualRoute = simplifyPoints(
                    orthogonalizeManualRoute(manualRaw, unit));
            if (manualRoute.size() >= 2) {
                return manualRoute;
            }
        }
        double pad = ARROW_OBSTACLE_PAD_PX * unit;
        List<Box> obstacles = obstacleBoxes(arrow, unit);
        List<Point2D.Double> raw = new ArrayList<>();
        raw.add(new Point2D.Double(x1, y1));
        if (Math.abs(x2 - x1) <= 0.5 * unit && y2 >= y1) {
            raw.add(new Point2D.Double(x2, y2));
            List<Point2D.Double> direct = ensureDrawableRoute(raw);
            if (!routeHitsObstacles(direct, obstacles, pad)) {
                return direct;
            }
            List<Point2D.Double> detour = routeAroundObstacles(arrow, unit, gridX, gridY, obstacles, pad);
            return detour != null ? detour : direct;
        }
        if (y2 >= y1 + 0.5 * unit) {
            double midY = (y1 + y2) / 2.0;
            raw.add(new Point2D.Double(x1, midY));
            raw.add(new Point2D.Double(x2, midY));
            raw.add(new Point2D.Double(x2, y2));
        } else {
            // Цель выше источника или вровень: обходим карточки сбоку,
            // сохраняя вход в верхнюю грань цели сверху вниз.
            double margin = ARROW_SIDE_MARGIN_PX * unit;
            double right = ceilToStep(
                    Math.max(x1 + arrow.fromHalfWidth(), x2 + arrow.toHalfWidth()) + margin,
                    gridX
            );
            double left = floorToStep(
                    Math.min(x1 - arrow.fromHalfWidth(), x2 - arrow.toHalfWidth()) - margin,
                    gridX
            );
            double rightCost = Math.abs(right - x1) + Math.abs(right - x2);
            double leftCost = Math.abs(left - x1) + Math.abs(left - x2);
            double sideX = rightCost <= leftCost ? right : left;
            double stub = ARROW_STUB_PX * unit;
            double downY = ceilToStep(y1 + stub, gridY);
            double upY = floorToStep(y2 - stub, gridY);
            if (downY <= y1) {
                downY = y1 + stub;
            }
            if (upY >= y2) {
                upY = y2 - stub;
            }
            raw.add(new Point2D.Double(x1, downY));
            raw.add(new Point2D.Double(sideX, downY));
            raw.add(new Point2D.Double(sideX, upY));
            raw.add(new Point2D.Double(x2, upY));
            raw.add(new Point2D.Double(x2, y2));
        }
        List<Point2D.Double> direct = ensureDrawableRoute(raw);
        if (!routeHitsObstacles(direct, obstacles, pad)) {
            return direct;
        }
        // Длинная связь через несколько слоёв (например, необязательный короткий путь
        // в обход промежуточной задачи) не должна проходить сквозь карточки.
        List<Point2D.Double> detour = routeAroundObstacles(arrow, unit, gridX, gridY, obstacles, pad);
        return detour != null ? detour : direct;
    }

    /**
     * Карточки, которые не являются источником или целью стрелки и через которые
     * маршрут проходить не должен. Вложенные карточки раскрытой задачи поглощаются
     * внешней карточкой-контейнером.
     */
    private List<Box> obstacleBoxes(ArrowSpec arrow, double unit) {
        double tol = 2.0 * unit + 1e-6;
        List<Box> candidates = new ArrayList<>();
        for (Box box : boxes.values()) {
            if (box.w <= 0 || box.h <= 0) {
                continue;
            }
            if (containsPoint(box, arrow.x1(), arrow.y1(), tol)
                    || containsPoint(box, arrow.x2(), arrow.y2(), tol)) {
                continue;
            }
            candidates.add(box);
        }
        List<Box> result = new ArrayList<>();
        for (Box box : candidates) {
            boolean contained = false;
            for (Box other : candidates) {
                if (other != box && containsBox(other, box)) {
                    contained = true;
                    break;
                }
            }
            if (!contained) {
                result.add(box);
            }
        }
        return result;
    }

    private static boolean containsPoint(Box box, double x, double y, double tol) {
        return x >= box.x - tol && x <= box.x + box.w + tol
                && y >= box.y - tol && y <= box.y + box.h + tol;
    }

    private static boolean containsBox(Box outer, Box inner) {
        double eps = 1e-6;
        return outer.x <= inner.x + eps
                && outer.y <= inner.y + eps
                && outer.x + outer.w >= inner.x + inner.w - eps
                && outer.y + outer.h >= inner.y + inner.h - eps
                && outer.w * outer.h > inner.w * inner.h + eps;
    }

    private boolean routeHitsObstacles(List<Point2D.Double> points, List<Box> obstacles, double pad) {
        if (obstacles.isEmpty()) {
            return false;
        }
        for (int i = 0; i < points.size() - 1; i++) {
            Point2D.Double a = points.get(i);
            Point2D.Double b = points.get(i + 1);
            for (Box box : obstacles) {
                if (segmentIntersectsBox(a.x, a.y, b.x, b.y, box, pad)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean segmentIntersectsBox(
            double ax, double ay, double bx, double by, Box box, double pad) {
        double left = box.x - pad;
        double right = box.x + box.w + pad;
        double top = box.y - pad;
        double bottom = box.y + box.h + pad;
        double segLeft = Math.min(ax, bx);
        double segRight = Math.max(ax, bx);
        double segTop = Math.min(ay, by);
        double segBottom = Math.max(ay, by);
        return segRight > left && segLeft < right && segBottom > top && segTop < bottom;
    }

    private boolean segmentClear(
            double ax, double ay, double bx, double by, List<Box> obstacles, double pad) {
        for (Box box : obstacles) {
            if (segmentIntersectsBox(ax, ay, bx, by, box, pad)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Обходной маршрут вокруг карточек-препятствий: выходим из источника вниз,
     * уходим на боковую вертикальную полосу вне карточек, поднимаемся/спускаемся
     * к цели и входим в её верхнюю грань сверху вниз. Кандидаты по Y перебираются
     * по сетке и границам карточек; выбирается самый короткий полностью свободный маршрут.
     */
    private List<Point2D.Double> routeAroundObstacles(
            ArrowSpec arrow,
            double unit,
            double gridX,
            double gridY,
            List<Box> obstacles,
            double pad
    ) {
        if (obstacles.isEmpty()) {
            return null;
        }
        double x1 = arrow.x1();
        double y1 = arrow.y1();
        double x2 = arrow.x2();
        double y2 = arrow.y2();
        double stub = ARROW_STUB_PX * unit;
        double margin = ARROW_SIDE_MARGIN_PX * unit;
        double spanTop = Math.min(y1, y2) - pad;
        double spanBottom = Math.max(y1, y2) + pad;
        List<Box> spanObstacles = new ArrayList<>();
        double rawMin = Math.min(x1 - arrow.fromHalfWidth(), x2 - arrow.toHalfWidth());
        double rawMax = Math.max(x1 + arrow.fromHalfWidth(), x2 + arrow.toHalfWidth());
        for (Box box : obstacles) {
            if (box.y + box.h <= spanTop || box.y >= spanBottom) {
                continue;
            }
            spanObstacles.add(box);
            rawMin = Math.min(rawMin, box.x);
            rawMax = Math.max(rawMax, box.x + box.w);
        }
        if (spanObstacles.isEmpty()) {
            return null;
        }
        double leftSide = floorToStep(rawMin - margin, gridX);
        double rightSide = ceilToStep(rawMax + margin, gridX);

        double firstExit = ceilToStep(y1 + stub, gridY);
        if (firstExit <= y1 + 1e-6) {
            firstExit = y1 + stub;
        }
        double baseEntry = floorToStep(y2 - stub, gridY);
        if (baseEntry >= y2 - 1e-6) {
            baseEntry = y2 - stub;
        }
        java.util.LinkedHashSet<Double> exitValues = new java.util.LinkedHashSet<>();
        exitValues.add(firstExit);
        java.util.LinkedHashSet<Double> entryValues = new java.util.LinkedHashSet<>();
        entryValues.add(baseEntry);
        for (Box box : spanObstacles) {
            double aboveObstacle = floorToStep(box.y - pad, gridY);
            if (aboveObstacle > y1 + 1e-6) {
                exitValues.add(aboveObstacle);
            }
            double before = ceilToStep(box.y + box.h + pad, gridY);
            if (before > firstExit + 1e-6) {
                exitValues.add(before);
            }
            double after = floorToStep(box.y - pad, gridY);
            if (after < baseEntry - 1e-6) {
                entryValues.add(after);
            }
            double belowObstacle = ceilToStep(box.y + box.h + pad, gridY);
            if (belowObstacle < baseEntry - 1e-6) {
                entryValues.add(belowObstacle);
            }
        }
        List<Double> exits = new ArrayList<>(exitValues);
        exits.sort(Double::compare);
        List<Double> entries = new ArrayList<>(entryValues);
        entries.sort((a, b) -> Double.compare(b, a));

        java.util.LinkedHashSet<Double> laneValues = new java.util.LinkedHashSet<>();
        laneValues.add(leftSide);
        laneValues.add(rightSide);
        laneValues.add(x1);
        laneValues.add(x2);
        laneValues.add(snapCoordinate((x1 + x2) / 2.0, gridX));
        for (Box box : spanObstacles) {
            laneValues.add(floorToStep(box.x - margin, gridX));
            laneValues.add(ceilToStep(box.x + box.w + margin, gridX));
        }
        boolean downward = y2 >= y1 + 0.5 * unit;
        List<Point2D.Double> best = null;
        double bestLength = Double.MAX_VALUE;
        double bendPenalty = ARROW_CORNER_PX * unit;
        for (double sideX : laneValues) {
            for (double exitY : exits) {
                if (!segmentClear(x1, y1, x1, exitY, obstacles, pad)) {
                    continue;
                }
                if (!segmentClear(x1, exitY, sideX, exitY, obstacles, pad)) {
                    continue;
                }
                for (double entryY : entries) {
                    if (downward && exitY > entryY + 1e-6) {
                        continue;
                    }
                    if (!segmentClear(sideX, exitY, sideX, entryY, obstacles, pad)) {
                        continue;
                    }
                    if (!segmentClear(sideX, entryY, x2, entryY, obstacles, pad)) {
                        continue;
                    }
                    if (!segmentClear(x2, entryY, x2, y2, obstacles, pad)) {
                        continue;
                    }
                    List<Point2D.Double> routeRaw = new ArrayList<>();
                    routeRaw.add(new Point2D.Double(x1, y1));
                    routeRaw.add(new Point2D.Double(x1, exitY));
                    routeRaw.add(new Point2D.Double(sideX, exitY));
                    routeRaw.add(new Point2D.Double(sideX, entryY));
                    routeRaw.add(new Point2D.Double(x2, entryY));
                    routeRaw.add(new Point2D.Double(x2, y2));
                    List<Point2D.Double> simplified = simplifyPoints(routeRaw);
                    if (simplified.size() < 2) {
                        continue;
                    }
                    double length = Math.abs(exitY - y1)
                            + Math.abs(sideX - x1)
                            + Math.abs(entryY - exitY)
                            + Math.abs(x2 - sideX)
                            + Math.abs(y2 - entryY)
                            + Math.max(0, simplified.size() - 2) * bendPenalty;
                    if (length < bestLength - 1e-6) {
                        bestLength = length;
                        best = simplified;
                    }
                }
            }
        }
        return best;
    }

    /**
     * Сдвигает выбранный сегмент ортогонального маршрута перпендикулярно его
     * направлению. Внутренние сегменты растягивают соседние, а крайние получают
     * аккуратный dogleg-изгиб, чтобы линия оставалась прямоугольной.
     */
    private List<Point2D.Double> dragRouteSegment(
            List<Point2D.Double> base,
            int segmentIndex,
            double dx,
            double dy,
            double gridScale
    ) {
        if (base.size() < 2) {
            return base;
        }
        double gridX = SNAP_GRID_X * gridScale;
        double gridY = SNAP_GRID_Y * gridScale;
        int n = base.size();
        int i = Math.max(0, Math.min(segmentIndex, n - 2));
        Point2D.Double a = base.get(i);
        Point2D.Double b = base.get(i + 1);
        boolean horizontal = Math.abs(b.x - a.x) >= Math.abs(b.y - a.y);
        List<Point2D.Double> out = new ArrayList<>(base);
        if (horizontal) {
            double rawY = a.y + dy;
            double newY = magneticCoordinate(rawY, snapCoordinate(rawY, gridY), gridY);
            if (i > 0 && i + 1 < n - 1) {
                out.set(i, new Point2D.Double(a.x, newY));
                out.set(i + 1, new Point2D.Double(b.x, newY));
            } else if (i == 0) {
                out.add(1, new Point2D.Double(a.x, newY));
                Point2D.Double oldB = out.get(2);
                out.set(2, new Point2D.Double(oldB.x, newY));
            } else {
                out.set(i, new Point2D.Double(a.x, newY));
                out.add(i + 1, new Point2D.Double(b.x, newY));
            }
        } else {
            double rawX = a.x + dx;
            double newX = magneticCoordinate(rawX, snapCoordinate(rawX, gridX), gridX);
            if (n == 2) {
                double length = Math.abs(b.y - a.y);
                double stub = Math.min(length * 0.3, 16.0 * Math.max(0.2, gridScale));
                double sign = Math.signum(b.y - a.y);
                if (sign == 0.0) {
                    sign = 1.0;
                }
                out.clear();
                out.add(a);
                out.add(new Point2D.Double(a.x, a.y + sign * stub));
                out.add(new Point2D.Double(newX, a.y + sign * stub));
                out.add(new Point2D.Double(newX, b.y - sign * stub));
                out.add(new Point2D.Double(b.x, b.y - sign * stub));
                out.add(b);
            } else if (i > 0 && i + 1 < n - 1) {
                out.set(i, new Point2D.Double(newX, a.y));
                out.set(i + 1, new Point2D.Double(newX, b.y));
            } else if (i == 0) {
                double length = Math.abs(b.y - a.y);
                double stub = Math.min(length * 0.35, 14.0 * Math.max(0.2, gridScale));
                double sign = Math.signum(b.y - a.y);
                if (sign == 0.0) {
                    sign = 1.0;
                }
                out.remove(1);
                out.add(1, new Point2D.Double(a.x, a.y + sign * stub));
                out.add(2, new Point2D.Double(newX, a.y + sign * stub));
                out.add(3, new Point2D.Double(newX, b.y));
            } else {
                double length = Math.abs(b.y - a.y);
                double stub = Math.min(length * 0.35, 14.0 * Math.max(0.2, gridScale));
                double sign = Math.signum(b.y - a.y);
                if (sign == 0.0) {
                    sign = 1.0;
                }
                out.remove(n - 2);
                int insertAt = out.size() - 1;
                out.add(insertAt, new Point2D.Double(newX, a.y));
                out.add(insertAt + 1, new Point2D.Double(newX, b.y - sign * stub));
                out.add(insertAt + 2, new Point2D.Double(b.x, b.y - sign * stub));
            }
        }
        return simplifyPoints(out);
    }

    private List<Point2D.Double> orthogonalizeManualRoute(List<Point2D.Double> raw, double unit) {
        if (raw.size() < 2) {
            return raw;
        }
        List<Point2D.Double> out = new ArrayList<>();
        out.add(raw.get(0));
        double eps = 1e-4;
        for (int i = 1; i < raw.size() - 1; i++) {
            Point2D.Double point = raw.get(i);
            Point2D.Double last = out.get(out.size() - 1);
            if (Math.abs(point.x - last.x) > eps && Math.abs(point.y - last.y) > eps) {
                out.add(new Point2D.Double(point.x, last.y));
            }
            if (last.distance(point) > eps) {
                out.add(point);
            }
        }
        Point2D.Double last = out.get(out.size() - 1);
        Point2D.Double end = raw.get(raw.size() - 1);
        double stub = ARROW_STUB_PX * unit;
        if (Math.abs(last.x - end.x) > eps) {
            if (last.y > end.y - stub) {
                double approachY = end.y - stub;
                out.add(new Point2D.Double(last.x, approachY));
                out.add(new Point2D.Double(end.x, approachY));
            } else {
                out.add(new Point2D.Double(end.x, last.y));
            }
        }
        out.add(end);
        return out;
    }

    private List<Point2D.Double> ensureDrawableRoute(List<Point2D.Double> raw) {
        List<Point2D.Double> points = simplifyPoints(raw);
        if (points.size() < 2) {
            Point2D.Double last = raw.get(raw.size() - 1);
            points.add(new Point2D.Double(last.x, last.y));
        }
        return points;
    }

    private List<Point2D.Double> simplifyPoints(List<Point2D.Double> raw) {
        List<Point2D.Double> out = new ArrayList<>();
        for (Point2D.Double point : raw) {
            if (out.isEmpty() || out.get(out.size() - 1).distance(point) > 1e-4) {
                out.add(point);
            }
        }
        boolean changed = true;
        while (changed && out.size() > 2) {
            changed = false;
            for (int i = 1; i < out.size() - 1; i++) {
                Point2D.Double a = out.get(i - 1);
                Point2D.Double b = out.get(i);
                Point2D.Double c = out.get(i + 1);
                double d1 = a.distance(b);
                double d2 = b.distance(c);
                double cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x);
                if (Math.abs(cross) <= 1e-6 * Math.max(1.0, d1 * d2)) {
                    out.remove(i);
                    changed = true;
                    break;
                }
            }
        }
        return out;
    }

    private Path2D roundedPath(List<Point2D.Double> points, double radius) {
        Path2D path = new Path2D.Double();
        if (points.isEmpty()) {
            return path;
        }
        Point2D.Double first = points.get(0);
        path.moveTo(first.x, first.y);
        for (int i = 1; i < points.size() - 1; i++) {
            Point2D.Double prev = points.get(i - 1);
            Point2D.Double cur = points.get(i);
            Point2D.Double next = points.get(i + 1);
            double d1 = cur.distance(prev);
            double d2 = cur.distance(next);
            if (d1 < 1e-6 || d2 < 1e-6) {
                continue;
            }
            double r = Math.min(radius, Math.min(d1, d2) / 2.0);
            double bx = cur.x + (prev.x - cur.x) / d1 * r;
            double by = cur.y + (prev.y - cur.y) / d1 * r;
            double ax = cur.x + (next.x - cur.x) / d2 * r;
            double ay = cur.y + (next.y - cur.y) / d2 * r;
            path.lineTo(bx, by);
            path.quadTo(cur.x, cur.y, ax, ay);
        }
        Point2D.Double last = points.get(points.size() - 1);
        path.lineTo(last.x, last.y);
        return path;
    }

    private void drawArrowHead(
            Graphics2D g2,
            double fromX,
            double fromY,
            double toX,
            double toY,
            Color color,
            double size,
            double alpha
    ) {
        double angle = Math.atan2(toY - fromY, toX - fromX);
        if (Math.abs(toY - fromY) > Math.abs(toX - fromX)) {
            angle = toY >= fromY ? Math.PI / 2.0 : -Math.PI / 2.0;
        }
        Path2D arrow = new Path2D.Double();
        arrow.moveTo(toX, toY);
        arrow.lineTo(toX - size * Math.cos(angle - Math.PI / 7), toY - size * Math.sin(angle - Math.PI / 7));
        arrow.lineTo(toX - size * Math.cos(angle + Math.PI / 7), toY - size * Math.sin(angle + Math.PI / 7));
        arrow.closePath();
        g2.setColor(OmarchyTheme.alpha(color, (int) Math.round(255 * alpha)));
        g2.fill(arrow);
    }

    private void drawArrowHandle(Graphics2D g2, double x, double y, Color color, double unit) {
        double r = 5.5 * unit;
        Ellipse2D.Double outer = new Ellipse2D.Double(x - r, y - r, r * 2.0, r * 2.0);
        g2.setColor(OmarchyTheme.alpha(OmarchyTheme.BG, 235));
        g2.fill(outer);
        g2.setColor(OmarchyTheme.alpha(color, 255));
        g2.setStroke(new BasicStroke((float) (1.6 * unit)));
        g2.draw(outer);
        double inner = 2.2 * unit;
        g2.fill(new Ellipse2D.Double(x - inner, y - inner, inner * 2.0, inner * 2.0));
    }

    private static RouteHandle routeMidpoint(List<Point2D.Double> points) {
        if (points.size() < 2) {
            return null;
        }
        double total = 0.0;
        for (int i = 0; i < points.size() - 1; i++) {
            total += points.get(i).distance(points.get(i + 1));
        }
        if (total <= 1e-6) {
            return null;
        }
        double half = total / 2.0;
        double walked = 0.0;
        for (int i = 0; i < points.size() - 1; i++) {
            Point2D.Double a = points.get(i);
            Point2D.Double b = points.get(i + 1);
            double length = a.distance(b);
            if (walked + length >= half && length > 1e-6) {
                double t = (half - walked) / length;
                double x = a.x + (b.x - a.x) * t;
                double y = a.y + (b.y - a.y) * t;
                return new RouteHandle(new Point2D.Double(x, y), Math.atan2(b.y - a.y, b.x - a.x));
            }
            walked += length;
        }
        Point2D.Double a = points.get(points.size() - 2);
        Point2D.Double b = points.get(points.size() - 1);
        return new RouteHandle(b, Math.atan2(b.y - a.y, b.x - a.x));
    }

    private void drawRouteHandle(Graphics2D g2, RouteHandle handle, Color color, double unit) {
        AffineTransform old = g2.getTransform();
        g2.translate(handle.point().x, handle.point().y);
        g2.rotate(handle.angle());
        double halfW = 7.0 * unit;
        double halfH = 2.6 * unit;
        g2.setColor(OmarchyTheme.alpha(OmarchyTheme.BG, 235));
        g2.fillRoundRect((int) Math.round(-halfW), (int) Math.round(-halfH),
                (int) Math.round(halfW * 2.0), (int) Math.round(halfH * 2.0),
                (int) Math.round(5.0 * unit), (int) Math.round(5.0 * unit));
        g2.setColor(OmarchyTheme.alpha(color, 255));
        g2.setStroke(new BasicStroke((float) (1.3 * unit)));
        g2.drawRoundRect((int) Math.round(-halfW), (int) Math.round(-halfH),
                (int) Math.round(halfW * 2.0), (int) Math.round(halfH * 2.0),
                (int) Math.round(5.0 * unit), (int) Math.round(5.0 * unit));
        g2.setTransform(old);
    }

    private void drawBottomArrows(Graphics2D g2) {
        if (bottomArrows.isEmpty() || getHeight() <= 0) {
            return;
        }
        double endY = getHeight() - 18.0;
        for (BottomArrow arrow : bottomArrows) {
            Color base = arrow.completed() ? OmarchyTheme.GREEN : pendingCompletionColor();
            double startX = arrow.worldX() * zoom + panX;
            double startY = arrow.worldY() * zoom + panY;
            if (startY >= endY - ARROW_HEAD - 2 || startX < -60 || startX > getWidth() + 60) {
                continue;
            }
            double factor = Math.max(0.0, Math.min(1.0, arrow.alpha()));
            if (factor <= 0.02) {
                continue;
            }
            double lineEndY = endY - ARROW_HEAD * 0.72;
            g2.setColor(OmarchyTheme.alpha(base, (int) Math.round(230 * factor)));
            g2.setStroke(new BasicStroke(2.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(new Line2D.Double(startX, startY, startX, lineEndY));
            Path2D arrowHead = new Path2D.Double();
            arrowHead.moveTo(startX, endY);
            arrowHead.lineTo(startX - 6.0, endY - ARROW_HEAD);
            arrowHead.lineTo(startX + 6.0, endY - ARROW_HEAD);
            arrowHead.closePath();
            g2.setColor(OmarchyTheme.alpha(base, (int) Math.round(255 * factor)));
            g2.fill(arrowHead);
        }
    }

    private void drawLinkPreview(Graphics2D g2) {
        if (linkingFromId == null || mouseWorld == null || linkSourceWorld == null) {
            return;
        }
        Point2D.Double target = mouseWorld;
        double toHalfWidth = 0.0;
        if (linkingToBottom) {
            target = new Point2D.Double(linkSourceWorld.x, toWorldY(getHeight() - 18.0));
        } else if (hoveredLinkTargetId != null) {
            Box targetBox = boxes.get(hoveredLinkTargetId);
            if (targetBox != null) {
                target = new Point2D.Double(targetBox.x + targetBox.w / 2.0, targetBox.y);
                toHalfWidth = targetBox.w / 2.0;
            }
        }
        Box sourceBox = boxes.get(linkingFromId);
        double fromHalfWidth = sourceBox == null || linkingFromEntry ? 0.0 : sourceBox.w / 2.0;
        double gridScale = linkingScope == null ? 1.0 : scopeScale(linkingScope);
        ArrowSpec preview = new ArrowSpec(
                linkSourceWorld.x, linkSourceWorld.y, target.x, target.y,
                fromHalfWidth, toHalfWidth,
                linkingFromEntry ? ArrowStyle.ENTRY : ArrowStyle.THIN,
                linkingFromEntry ? entryColor() : OmarchyTheme.BLUE,
                1.0, gridScale, null, null, true, false, null,
                linkingFromId
        );
        drawDashedPreview(g2, preview);
    }

    private void drawArrowRetargetPreview(Graphics2D g2) {
        if (retargetFromId == null || mouseWorld == null || retargetSourceWorld == null) {
            return;
        }
        Point2D.Double target = mouseWorld;
        double toHalfWidth = 0.0;
        if (retargetTargetId != null) {
            Box targetBox = boxes.get(retargetTargetId);
            if (targetBox != null) {
                target = new Point2D.Double(targetBox.x + targetBox.w / 2.0, targetBox.y);
                toHalfWidth = targetBox.w / 2.0;
            }
        }
        ArrowSpec preview = new ArrowSpec(
                retargetSourceWorld.x, retargetSourceWorld.y, target.x, target.y,
                retargetFromHalfWidth, toHalfWidth,
                retargetStyle, OmarchyTheme.BLUE, 1.0, retargetGridScale, null, null,
                retargetDashed, retargetDashDot, null,
                retargetFromId
        );
        drawDashedPreview(g2, preview);
    }

    private void drawDashedPreview(Graphics2D g2, ArrowSpec preview) {
        double unit = screenUnit();
        List<Point2D.Double> points = routeArrow(preview, unit);
        Path2D path = roundedPath(points, ARROW_CORNER_PX * unit);
        Color color = preview.color();
        g2.setColor(color);
        float strokeWidth = (float) (1.6 * unit);
        float dash = (float) (6.0 * unit);
        float gap = (float) (4.0 * unit);
        float[] pattern;
        if (preview.dashDot()) {
            pattern = new float[]{(float) (8.0 * unit), gap, (float) (2.0 * unit), gap};
        } else if (preview.dashed()) {
            pattern = new float[]{dash, gap};
        } else {
            pattern = new float[]{dash, gap};
        }
        g2.setStroke(new BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                1f, pattern, 0f));
        g2.draw(path);
        Point2D.Double end = points.get(points.size() - 1);
        Point2D.Double prev = points.get(points.size() - 2);
        drawArrowHead(g2, prev.x, prev.y, end.x, end.y, color, 9.0 * unit, 1.0);
    }

    private LinkKey routeKey(ArrowSpec arrow) {
        if (arrow.dependencyFromId() == null || arrow.dependencyToId() == null) {
            return null;
        }
        long anchor = arrow.sourceTaskId() != null
                ? arrow.sourceTaskId()
                : arrow.dependencyFromId();
        String kind = arrow.style() == ArrowStyle.ENTRY
                ? ArrowRouteRepository.KIND_ENTRY
                : ArrowRouteRepository.KIND_DEPENDENCY;
        return new LinkKey(kind, anchor, arrow.dependencyFromId(), arrow.dependencyToId());
    }

    private void persistManualArrowRoute(LinkKey key, List<Point2D.Double> offsets) {
        if (key == null || !(layoutRepository instanceof ArrowRouteRepository routeRepository)) {
            return;
        }
        List<ArrowRoutePoint> points = offsets.stream()
                .map(point -> new ArrowRoutePoint(point.x, point.y))
                .toList();
        try {
            routeRepository.replaceArrowRoute(
                    key.kind(), key.anchorTaskId(), key.fromTaskId(), key.toTaskId(), points);
        } catch (DataAccessException e) {
            log.error("Не удалось сохранить ручной маршрут стрелки {} -> {}",
                    key.fromTaskId(), key.toTaskId(), e);
            showError("Ошибка сохранения стрелки: " + e.getMessage());
        }
    }

    private void clearRouteDragState() {
        draggingRouteKey = null;
        draggingRouteBasePoints = null;
        draggingRouteSegment = -1;
        draggingRouteStartWorld = null;
        draggingRouteGridScale = 1.0;
        draggingRouteMoved = false;
    }

    private void drawZoomBadge(Graphics2D g2) {
        String text = String.format("×%.2f", zoom);
        Font font = OmarchyTheme.mono(Font.BOLD, 10);
        g2.setFont(font);
        FontMetrics metrics = g2.getFontMetrics();
        int w = metrics.stringWidth(text) + 18;
        int h = 24;
        int x = 14;
        int y = getHeight() - h - 14;
        g2.setColor(OmarchyTheme.alpha(OmarchyTheme.SURFACE, 220));
        g2.fillRoundRect(x, y, w, h, 8, 8);
        g2.setColor(OmarchyTheme.BORDER);
        g2.drawRoundRect(x, y, w, h, 8, 8);
        g2.setColor(OmarchyTheme.TEXT_DIM);
        g2.drawString(text, x + 9, y + (h - metrics.getHeight()) / 2 + metrics.getAscent());
    }

    // ---------------------------------------------------------------- события

    private void handleMousePressed(MouseEvent e) {
        if (!SwingUtilities.isLeftMouseButton(e)) {
            return;
        }
        requestFocusInWindow();
        dragJustMoved = false;
        Point2D.Double world = toWorld(e.getPoint());
        ArrowHit endpointHit = findArrowAt(world.x, world.y, true);
        if (endpointHit != null) {
            startArrowRetarget(endpointHit, world);
            return;
        }
        Hit hit = hitTest(world.x, world.y);
        if (hit.kind() == HitKind.NONE) {
            ArrowHit arrowHit = findArrowAt(world.x, world.y, false);
            if (arrowHit != null) {
                startArrowRouteDrag(arrowHit, world);
                return;
            }
        }
        switch (hit.kind()) {
            case OUT_PORT -> {
                Task source = tasks.get(hit.taskId());
                if (source == null) {
                    return;
                }
                linkingFromId = hit.taskId();
                linkingScope = hit.scope();
                hoveredLinkTargetId = null;
                linkingToBottom = false;
                linkingFromEntry = false;
                linkSourceWorld = portWorld(source, boxes.get(source.getId()));
                mouseWorld = world;
                repaint();
            }
            case ENTRY_HANDLE -> {
                Underline underline = underlines.get(hit.taskId());
                if (underline == null) {
                    return;
                }
                linkingFromId = hit.taskId();
                linkingScope = ScopeKey.child(hit.taskId());
                linkingFromEntry = true;
                linkingToBottom = false;
                hoveredLinkTargetId = null;
                linkSourceWorld = new Point2D.Double(
                        (underline.x1() + underline.x2()) / 2.0, underline.y());
                mouseWorld = world;
                setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
                repaint();
            }
            case TASK -> {
                selectedTaskId = hit.taskId();
                onSelect.accept(hit.taskId());
                startTaskDrag(hit.taskId(), world);
                repaint();
            }
            case COMPLETE_TOGGLE -> {
                selectedTaskId = hit.taskId();
                onSelect.accept(hit.taskId());
                toggleTaskCompletion(hit.taskId());
                repaint();
            }
            case TREE_START -> {
                TaskTree tree = trees.get(hit.treeId());
                if (tree == null) {
                    return;
                }
                draggingTreeId = hit.treeId();
                draggingMoved = false;
                dragStartWorld = world;
                dragStartTreePosition = new Point2D.Double(tree.x(), tree.y());
                repaint();
            }
            case EMPTY_INNER -> {
                // Клик по пустой области подзадач не панорамирует холст.
            }
            case NONE -> {
                panning = true;
                panAnchorScreen = e.getPoint();
                panAnchorPanX = panX;
                panAnchorPanY = panY;
            }
        }
    }

    private void startTaskDrag(long taskId, Point2D.Double world) {
        Box box = boxes.get(taskId);
        ScopeKey scope = scopeByTask.get(taskId);
        Point2D.Double origin = scope == null ? null : scopeOrigins.get(scope);
        if (box == null || origin == null) {
            return;
        }
        draggingTaskId = taskId;
        draggingTaskMoved = false;
        dragStartWorld = world;
        dragStartLocal = new Point2D.Double(box.x - origin.x, box.y - origin.y);
        dragVisualLocal = dragStartLocal;
    }

    private void startArrowRouteDrag(ArrowHit hit, Point2D.Double world) {
        ArrowSpec arrow = hit.arrow();
        LinkKey key = routeKey(arrow);
        if (key == null) {
            return;
        }
        ensureLayout();
        List<Point2D.Double> points = routeArrow(arrow, screenUnit());
        if (points.size() < 2) {
            return;
        }
        draggingRouteKey = key;
        draggingRouteBasePoints = List.copyOf(points);
        draggingRouteSegment = Math.max(0, Math.min(hit.segmentIndex(), points.size() - 2));
        draggingRouteStartWorld = new Point2D.Double(world.x, world.y);
        draggingRouteGridScale = arrow.gridScale() > 1e-9 ? arrow.gridScale() : 1.0;
        draggingRouteMoved = false;
        mouseWorld = world;
        setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        onStatus.accept("Потяните линию, чтобы изменить изгиб стрелки; наконечник — сменить цель");
        repaint();
    }

    private void startArrowRetarget(ArrowHit hit, Point2D.Double world) {
        ArrowSpec arrow = hit.arrow();
        if (arrow.dependencyFromId() == null || arrow.dependencyToId() == null) {
            return;
        }
        retargetFromId = arrow.dependencyFromId();
        retargetOldToId = arrow.dependencyToId();
        retargetEntry = arrow.style() == ArrowStyle.ENTRY;
        retargetScope = retargetEntry
                ? ScopeKey.child(retargetFromId)
                : scopeByTask.get(retargetFromId);
        retargetSourceWorld = new Point2D.Double(arrow.x1(), arrow.y1());
        retargetFromHalfWidth = arrow.fromHalfWidth();
        retargetGridScale = arrow.gridScale() > 1e-9 ? arrow.gridScale() : 1.0;
        retargetStyle = arrow.style();
        retargetDashed = arrow.dashed();
        retargetDashDot = arrow.dashDot();
        retargetTargetId = null;
        mouseWorld = world;
        hoveredTaskId = null;
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        onStatus.accept("Потяните стрелку к другой задаче, чтобы изменить её цель");
        repaint();
    }

    private void clearRetargetState() {
        retargetFromId = null;
        retargetOldToId = null;
        retargetScope = null;
        retargetSourceWorld = null;
        retargetTargetId = null;
        retargetEntry = false;
        mouseWorld = null;
    }

    private static DependencyKind dependencyKindFor(MouseEvent e) {
        if (e.isAltDown() || e.isControlDown()) {
            return DependencyKind.ALTERNATIVE;
        }
        if (e.isShiftDown()) {
            return DependencyKind.OPTIONAL;
        }
        return DependencyKind.REQUIRED;
    }

    private boolean dependencyExists(Long fromId, Long toId) {
        if (fromId == null || toId == null) {
            return false;
        }
        for (TaskDependency dependency : dependencies) {
            if (dependency.fromId() == fromId && dependency.toId() == toId) {
                return true;
            }
        }
        return false;
    }

    private String taskName(long taskId) {
        Task task = tasks.get(taskId);
        return task == null ? String.valueOf(taskId) : task.getName();
    }

    private void persistManualPosition(long taskId) {
        Point2D.Double position = manualPositions.get(taskId);
        if (position == null || !(layoutRepository instanceof ManualLayoutRepository manualRepository)) {
            return;
        }
        try {
            manualRepository.saveManualPosition(taskId, position.x, position.y);
        } catch (DataAccessException e) {
            log.error("Не удалось сохранить ручную позицию задачи {}", taskId, e);
            showError("Ошибка сохранения: " + e.getMessage());
        }
    }

    private void handleMouseDragged(MouseEvent e) {
        Point2D.Double world = toWorld(e.getPoint());
        if (linkingFromId != null) {
            mouseWorld = world;
            Long targetId = findLinkTarget(world, linkingFromId, linkingScope);
            linkingToBottom = !linkingFromEntry && targetId == null && isExitDropScreenY(e.getY());
            hoveredLinkTargetId = linkingToBottom ? null : targetId;
            repaint();
            return;
        }
        if (retargetFromId != null) {
            mouseWorld = world;
            retargetTargetId = findLinkTarget(world, retargetFromId, retargetScope);
            repaint();
            return;
        }
        if (draggingRouteKey != null && draggingRouteBasePoints != null
                && draggingRouteStartWorld != null) {
            double dx = world.x - draggingRouteStartWorld.x;
            double dy = world.y - draggingRouteStartWorld.y;
            if (!draggingRouteMoved
                    && Math.hypot(dx, dy) * zoom < DRAG_THRESHOLD_PX) {
                return;
            }
            draggingRouteMoved = true;
            mouseWorld = world;
            List<Point2D.Double> updated = dragRouteSegment(
                    draggingRouteBasePoints,
                    draggingRouteSegment,
                    dx,
                    dy,
                    draggingRouteGridScale
            );
            Point2D.Double start = updated.get(0);
            List<Point2D.Double> offsets = new ArrayList<>();
            for (int i = 1; i < updated.size() - 1; i++) {
                Point2D.Double point = updated.get(i);
                offsets.add(new Point2D.Double(point.x - start.x, point.y - start.y));
            }
            manualArrowRoutes.put(draggingRouteKey, List.copyOf(offsets));
            repaint();
            return;
        }
        if (draggingTaskId != null && dragStartWorld != null && dragStartLocal != null) {
            double dx = world.x - dragStartWorld.x;
            double dy = world.y - dragStartWorld.y;
            if (!draggingTaskMoved && Math.hypot(dx, dy) * zoom < DRAG_THRESHOLD_PX) {
                return;
            }
            draggingTaskMoved = true;
            setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            double scale = taskScale(draggingTaskId);
            Point2D.Double next = new Point2D.Double(
                    snapCoordinate(dragStartLocal.x + dx, SNAP_GRID_X * scale),
                    snapCoordinate(dragStartLocal.y + dy, SNAP_GRID_Y * scale)
            );
            double rawX = dragStartLocal.x + dx;
            double rawY = dragStartLocal.y + dy;
            dragVisualLocal = new Point2D.Double(
                    magneticCoordinate(rawX, next.x, SNAP_GRID_X * scale),
                    magneticCoordinate(rawY, next.y, SNAP_GRID_Y * scale)
            );
            Point2D.Double current = manualPositions.get(draggingTaskId);
            if (current == null || current.distance(next) > 1e-6) {
                manualPositions.put(draggingTaskId, next);
            }
            layoutPass();
            repaint();
            return;
        }
        if (draggingTreeId != null && dragStartWorld != null && dragStartTreePosition != null) {
            TaskTree tree = trees.get(draggingTreeId);
            if (tree != null) {
                double rawX = dragStartTreePosition.x + (world.x - dragStartWorld.x);
                double rawY = dragStartTreePosition.y + (world.y - dragStartWorld.y);
                double nextX = magneticCoordinate(rawX, snapCoordinate(rawX, SNAP_GRID_X),
                        SNAP_GRID_X);
                double nextY = magneticCoordinate(rawY, snapCoordinate(rawY, SNAP_GRID_Y),
                        SNAP_GRID_Y);
                if (Math.abs(tree.x() - nextX) > 1e-9 || Math.abs(tree.y() - nextY) > 1e-9) {
                    trees.put(tree.id(), tree.withPosition(nextX, nextY));
                    draggingMoved = true;
                    rebuildLayout();
                    repaint();
                }
            }
            return;
        }
        if (panning && panAnchorScreen != null) {
            viewInitialized = true;
            panX = panAnchorPanX + (e.getX() - panAnchorScreen.x);
            panY = panAnchorPanY + (e.getY() - panAnchorScreen.y);
            rebuildLayout();
            repaint();
        }
    }

    private void handleMouseReleased(MouseEvent e) {
        Point2D.Double world = toWorld(e.getPoint());
        if (draggingRouteKey != null) {
            LinkKey key = draggingRouteKey;
            boolean moved = draggingRouteMoved;
            clearRouteDragState();
            setCursor(Cursor.getDefaultCursor());
            if (moved) {
                List<Point2D.Double> offsets = manualArrowRoutes.getOrDefault(key, List.of());
                persistManualArrowRoute(key, offsets);
                onStatus.accept("Маршрут стрелки изменён вручную");
            }
            repaint();
            return;
        }
        if (linkingFromId != null) {
            long fromId = linkingFromId;
            ScopeKey sourceScope = linkingScope;
            boolean fromEntry = linkingFromEntry;
            linkingFromId = null;
            linkingScope = null;
            linkSourceWorld = null;
            mouseWorld = null;
            hoveredLinkTargetId = null;
            linkingToBottom = false;
            linkingFromEntry = false;
            setCursor(Cursor.getDefaultCursor());
            Hit hit = hitTest(world.x, world.y);
            Long targetId = linkTargetId(hit);
            if (!fromEntry && targetId == null && isExitDropScreenY(e.getY())) {
                try {
                    if (taskService.findExitTaskIds().contains(fromId)) {
                        onStatus.accept("Стрелка выхода из подгруппы уже существует");
                    } else {
                        taskService.addExit(fromId);
                        onStatus.accept("Стрелка выхода из подгруппы добавлена: " + taskName(fromId));
                        onDataChanged.run();
                    }
                } catch (ValidationException ex) {
                    showError(ex.getMessage());
                } catch (DataAccessException ex) {
                    log.error("Не удалось добавить стрелку выхода от задачи {}", fromId, ex);
                    showError("Ошибка сохранения: " + ex.getMessage());
                }
                repaint();
                return;
            }
            if (targetId != null) {
                if (fromEntry) {
                    Task targetTask = tasks.get(targetId);
                    if (targetTask == null || !Objects.equals(targetTask.getParentId(), fromId)) {
                        onStatus.accept("Входная линия строится только к прямой подзадаче");
                    } else {
                        try {
                            taskService.addEntry(fromId, targetId);
                            onStatus.accept("Входная линия добавлена: "
                                    + taskName(fromId) + " → " + taskName(targetId));
                            onDataChanged.run();
                        } catch (ValidationException ex) {
                            onStatus.accept(ex.getMessage());
                        } catch (DataAccessException ex) {
                            log.error("Не удалось добавить входную линию {} -> {}", fromId, targetId, ex);
                            showError("Ошибка сохранения: " + ex.getMessage());
                        }
                    }
                } else if (targetId == fromId) {
                    onStatus.accept("Задачу нельзя связать саму с собой");
                } else if (!Objects.equals(sourceScope, hit.scope())) {
                    onStatus.accept("Связи между подзадачами прокладываются внутри одной области задач");
                } else {
                    try {
                        DependencyKind kind = dependencyKindFor(e);
                        taskService.addDependency(fromId, targetId, kind);
                        onStatus.accept(switch (kind) {
                            case ALTERNATIVE -> "Альтернативная связь добавлена (ИЛИ, штрихпунктир): "
                                    + fromId + " → " + targetId;
                            case OPTIONAL -> "Необязательная связь добавлена (пунктир): "
                                    + fromId + " → " + targetId;
                            case REQUIRED -> "Зависимость добавлена: " + fromId + " → " + targetId;
                        });
                        onDataChanged.run();
                    } catch (ValidationException ex) {
                        showError(ex.getMessage());
                    } catch (DataAccessException ex) {
                        log.error("Не удалось добавить зависимость {} -> {}", fromId, targetId, ex);
                        showError("Ошибка сохранения: " + ex.getMessage());
                    }
                }
            }
            repaint();
            return;
        }
        if (retargetFromId != null) {
            long fromId = retargetFromId;
            long oldToId = retargetOldToId;
            ScopeKey sourceScope = retargetScope;
            boolean entryLink = retargetEntry;
            clearRetargetState();
            setCursor(Cursor.getDefaultCursor());
            Hit hit = hitTest(world.x, world.y);
            Long targetId = linkTargetId(hit);
            if (targetId == null) {
                repaint();
                return;
            }
            if (targetId == fromId) {
                onStatus.accept("Задачу нельзя связать саму с собой");
            } else if (entryLink) {
                Task targetTask = tasks.get(targetId);
                if (targetTask == null || !Objects.equals(targetTask.getParentId(), fromId)) {
                    onStatus.accept("Входная линия строится только к прямой подзадаче");
                } else if (targetId.longValue() != oldToId) {
                    try {
                        taskService.changeEntryTarget(fromId, oldToId, targetId);
                        onStatus.accept("Цель входной линии изменена: "
                                + taskName(fromId) + " → " + taskName(targetId));
                        onDataChanged.run();
                    } catch (ValidationException ex) {
                        onStatus.accept(ex.getMessage());
                    } catch (DataAccessException ex) {
                        log.error("Не удалось изменить цель входной линии {} ({} -> {})",
                                fromId, oldToId, targetId, ex);
                        showError("Ошибка сохранения: " + ex.getMessage());
                    }
                }
            } else if (!Objects.equals(sourceScope, hit.scope())) {
                onStatus.accept("Связи между подзадачами прокладываются внутри одной области задач");
            } else if (targetId.longValue() != oldToId) {
                try {
                    String fromName = taskName(fromId);
                    String targetName = taskName(targetId);
                    taskService.changeDependencyTarget(fromId, oldToId, targetId);
                    onStatus.accept("Цель стрелки изменена: " + fromName + " → " + targetName);
                    onDataChanged.run();
                } catch (ValidationException ex) {
                    showError(ex.getMessage());
                } catch (DataAccessException ex) {
                    log.error("Не удалось изменить цель зависимости {} ({} -> {})",
                            fromId, oldToId, targetId, ex);
                    showError("Ошибка сохранения: " + ex.getMessage());
                }
            }
            repaint();
            return;
        }
        if (draggingTaskId != null) {
            long taskId = draggingTaskId;
            boolean moved = draggingTaskMoved;
            draggingTaskId = null;
            draggingTaskMoved = false;
            dragStartLocal = null;
            dragStartWorld = null;
            dragVisualLocal = null;
            if (moved) {
                dragJustMoved = true;
                persistManualPosition(taskId);
                rebuildLayout();
                setCursor(Cursor.getDefaultCursor());
            } else {
                layoutPass();
            }
            repaint();
            return;
        }
        if (draggingTreeId != null) {
            long treeId = draggingTreeId;
            boolean moved = draggingMoved;
            draggingTreeId = null;
            draggingMoved = false;
            dragStartWorld = null;
            dragStartTreePosition = null;
            TaskTree tree = trees.get(treeId);
            if (moved && tree != null) {
                double snappedX = snapCoordinate(tree.x(), SNAP_GRID_X);
                double snappedY = snapCoordinate(tree.y(), SNAP_GRID_Y);
                TaskTree snapped = tree.withPosition(snappedX, snappedY);
                trees.put(treeId, snapped);
                rebuildLayout();
                if (taskService.supportsTrees()) {
                    try {
                        taskService.moveTree(treeId, snappedX, snappedY);
                    } catch (ValidationException ex) {
                        showError(ex.getMessage());
                    } catch (DataAccessException ex) {
                        log.error("Не удалось сохранить положение дерева {}", treeId, ex);
                        showError("Ошибка сохранения: " + ex.getMessage());
                    }
                }
            }
            repaint();
            return;
        }
        panning = false;
        panAnchorScreen = null;
    }

    private void handleMouseClicked(MouseEvent e) {
        if (dragJustMoved) {
            dragJustMoved = false;
            return;
        }
        if (!SwingUtilities.isLeftMouseButton(e) || e.getClickCount() < 2) {
            return;
        }
        Point2D.Double world = toWorld(e.getPoint());
        // Двойной клик по стрелке не должен восприниматься как клик по пустому месту
        // и создавать новую задачу.
        if (findArrowAt(world.x, world.y, true) != null) {
            return;
        }
        Hit hit = hitTest(world.x, world.y);
        if (hit.kind() == HitKind.NONE && findArrowAt(world.x, world.y, false) != null) {
            return;
        }
        switch (hit.kind()) {
            case TASK -> {
                if (hit.taskId() != null) {
                    onEditTask.accept(hit.taskId());
                }
            }
            case ENTRY_HANDLE -> {
                if (hit.taskId() != null) {
                    onEditTask.accept(hit.taskId());
                }
            }
            case EMPTY_INNER -> {
                Point2D.Double origin = childOrigins.get(hit.taskId());
                double ox = origin == null ? 0 : origin.x;
                double oy = origin == null ? 0 : origin.y;
                onCreateAt.create(hit.taskId(), Math.max(MIN_LOCAL, world.x - ox + 24.0),
                        Math.max(MIN_LOCAL, world.y - oy));
            }
            case TREE_START -> {
                if (hit.treeId() != null) {
                    TaskTree tree = trees.get(hit.treeId());
                    Point2D.Double free = newRootTaskPosition(hit.treeId());
                    onCreateAt.createRoot(hit.treeId(), free.x, free.y);
                }
            }
            case NONE -> {
                Long parentId = creationParentId();
                if (parentId != null) {
                    Point2D.Double origin = childOrigins.get(parentId);
                    double ox = origin == null ? 0 : origin.x;
                    double oy = origin == null ? 0 : origin.y;
                    onCreateAt.create(parentId, Math.max(MIN_LOCAL, world.x - ox + 24.0),
                            Math.max(MIN_LOCAL, world.y - oy));
                } else {
                    TaskTree tree = nearestTree(world.x, world.y);
                    if (tree != null) {
                        onCreateAt.createRoot(
                                tree.id(),
                                Math.max(MIN_LOCAL, world.x - tree.x() + CARD_W / 2.0),
                                Math.max(MIN_LOCAL, world.y - tree.y() - START_H)
                        );
                    }
                }
            }
            default -> {
                // двойной клик по порту не создаёт задач
            }
        }
    }

    private void handleMouseMoved(MouseEvent e) {
        Point2D.Double world = toWorld(e.getPoint());
        ArrowHit endpointHit = findArrowAt(world.x, world.y, true);
        Hit hit = endpointHit != null ? Hit.none() : hitTest(world.x, world.y);
        ArrowHit arrowHit = endpointHit;
        if (arrowHit == null && hit.kind() == HitKind.NONE) {
            arrowHit = findArrowAt(world.x, world.y, false);
        }
        Long nextArrowFrom = arrowHit == null ? null : arrowHit.arrow().dependencyFromId();
        Long nextArrowTo = arrowHit == null ? null : arrowHit.arrow().dependencyToId();
        boolean changed = !Objects.equals(nextArrowFrom, hoveredArrowFromId)
                || !Objects.equals(nextArrowTo, hoveredArrowToId);
        if (changed) {
            hoveredArrowFromId = nextArrowFrom;
            hoveredArrowToId = nextArrowTo;
        }
        Long nextHovered = arrowHit == null
                && (hit.kind() == HitKind.TASK
                || hit.kind() == HitKind.EMPTY_INNER
                || hit.kind() == HitKind.COMPLETE_TOGGLE)
                ? hit.taskId() : null;
        if (!Objects.equals(nextHovered, hoveredTaskId)) {
            hoveredTaskId = nextHovered;
            changed = true;
        }
        Long nextPort = arrowHit == null && hit.kind() == HitKind.OUT_PORT ? hit.taskId() : null;
        if (!Objects.equals(nextPort, hoveredPortTaskId)) {
            hoveredPortTaskId = nextPort;
            changed = true;
        }
        Long nextEntryParent = arrowHit == null && hit.kind() == HitKind.ENTRY_HANDLE
                ? hit.taskId() : null;
        if (!Objects.equals(nextEntryParent, hoveredEntryParentId)) {
            hoveredEntryParentId = nextEntryParent;
            changed = true;
        }
        if (changed) {
            repaint();
        }
        int cursor;
        if (arrowHit != null) {
            cursor = Cursor.HAND_CURSOR;
        } else {
            cursor = switch (hit.kind()) {
                case TASK -> Cursor.MOVE_CURSOR;
                case TREE_START, EMPTY_INNER, COMPLETE_TOGGLE -> Cursor.HAND_CURSOR;
                case OUT_PORT, ENTRY_HANDLE -> Cursor.CROSSHAIR_CURSOR;
                default -> Cursor.DEFAULT_CURSOR;
            };
        }
        if (getCursor().getType() != cursor) {
            setCursor(Cursor.getPredefinedCursor(cursor));
        }
    }

    private boolean isExitDropScreenY(double screenY) {
        return getHeight() > 0 && screenY >= getHeight() - EXIT_DROP_ZONE_PX;
    }

    private void handleMouseWheel(MouseWheelEvent e) {
        double factor = Math.pow(1.12, -e.getPreciseWheelRotation());
        setZoomAt(zoom * factor, e.getX(), e.getY());
    }

    private Point2D.Double toWorld(Point screenPoint) {
        return new Point2D.Double(toWorldX(screenPoint.x), toWorldY(screenPoint.y));
    }

    private double toWorldX(double screenX) {
        return (screenX - panX) / zoom;
    }

    private double toWorldY(double screenY) {
        return (screenY - panY) / zoom;
    }

    private TaskTree nearestTree(double worldX, double worldY) {
        TaskTree nearest = null;
        double best = Double.MAX_VALUE;
        for (TaskTree tree : trees.values()) {
            double cx = tree.x();
            double cy = tree.y() + START_H / 2.0;
            double score = Math.hypot(worldX - cx, worldY - cy);
            if (score < best) {
                best = score;
                nearest = tree;
            }
        }
        return nearest;
    }

    private Point2D.Double portWorld(Task task, Box box) {
        if (task == null || box == null) {
            return new Point2D.Double(0, 0);
        }
        return new Point2D.Double(box.x + box.w / 2.0, box.y + box.h);
    }

    private Long linkTargetId(Hit hit) {
        if (hit == null || hit.taskId() == null) {
            return null;
        }
        if (hit.kind() == HitKind.TASK
                || hit.kind() == HitKind.EMPTY_INNER
                || hit.kind() == HitKind.ENTRY_HANDLE) {
            return hit.taskId();
        }
        return null;
    }

    private Long findLinkTarget(Point2D.Double world, long fromId, ScopeKey sourceScope) {
        Hit hit = hitTest(world.x, world.y);
        Long targetId = linkTargetId(hit);
        if (targetId == null || targetId == fromId || !Objects.equals(sourceScope, hit.scope())) {
            return null;
        }
        return targetId;
    }

    private ArrowHit findArrowAt(double worldX, double worldY, boolean endpointOnly) {
        ensureLayout();
        if (arrows.isEmpty()) {
            return null;
        }
        double unit = screenUnit();
        ArrowHit best = null;
        double bestScore = Double.MAX_VALUE;
        for (ArrowSpec arrow : arrows) {
            if (arrow.dependencyFromId() == null || arrow.dependencyToId() == null) {
                continue;
            }
            double alpha = Math.max(0.0, Math.min(1.0, arrow.alpha()));
            if (alpha <= 0.02) {
                continue;
            }
            List<Point2D.Double> points = routeArrow(arrow, unit);
            if (points.size() < 2) {
                continue;
            }
            Point2D.Double end = points.get(points.size() - 1);
            double endDist = Math.hypot(worldX - end.x, worldY - end.y);
            double endpointRadius = ARROW_ENDPOINT_HIT_PX * unit;
            if (endpointOnly) {
                if (endDist <= endpointRadius && endDist < bestScore) {
                    best = new ArrowHit(arrow, end, endDist, true, points.size() - 2);
                    bestScore = endDist;
                }
                continue;
            }
            double lineRadius = (arrow.style() == ArrowStyle.THICK
                    ? ARROW_LINE_HIT_PX + 1.5
                    : ARROW_LINE_HIT_PX) * unit;
            ClosestSegment closest = closestOnPolyline(points, worldX, worldY);
            if (endDist <= endpointRadius) {
                double score = endDist * 0.75;
                if (score < bestScore) {
                    best = new ArrowHit(arrow, end, endDist, true, points.size() - 2);
                    bestScore = score;
                }
            } else if (closest.distance() <= lineRadius && closest.distance() < bestScore) {
                best = new ArrowHit(arrow, end, closest.distance(), false, closest.index());
                bestScore = closest.distance();
            }
        }
        return best;
    }

    private static ClosestSegment closestOnPolyline(
            List<Point2D.Double> points, double x, double y) {
        double best = Double.MAX_VALUE;
        int bestIndex = 0;
        double bestX = x;
        double bestY = y;
        for (int i = 0; i < points.size() - 1; i++) {
            Point2D.Double a = points.get(i);
            Point2D.Double b = points.get(i + 1);
            double dx = b.x - a.x;
            double dy = b.y - a.y;
            double lengthSq = dx * dx + dy * dy;
            double t;
            if (lengthSq <= 1e-12) {
                t = 0.0;
            } else {
                t = ((x - a.x) * dx + (y - a.y) * dy) / lengthSq;
                t = Math.max(0.0, Math.min(1.0, t));
            }
            double px = a.x + t * dx;
            double py = a.y + t * dy;
            double distance = Math.hypot(x - px, y - py);
            if (distance < best) {
                best = distance;
                bestIndex = i;
                bestX = px;
                bestY = py;
            }
        }
        return new ClosestSegment(best, bestIndex, bestX, bestY);
    }

    private Hit hitTest(double worldX, double worldY) {
        ensureLayout();
        for (TaskTree tree : trees.values()) {
            double startX = tree.x() - START_W / 2.0;
            double startY = tree.y();
            if (worldX >= startX && worldX <= startX + START_W
                    && worldY >= startY && worldY <= startY + START_H) {
                return new Hit(HitKind.TREE_START, null, tree.id(), null);
            }
            Hit hit = hitScope(ScopeKey.root(tree.id()), worldX, worldY);
            if (hit.kind() != HitKind.NONE) {
                return hit;
            }
        }
        return Hit.none();
    }

    private Hit hitScope(ScopeKey scope, double worldX, double worldY) {
        List<Task> scopeTasks = childrenByScope.getOrDefault(scope, List.of());
        for (int i = scopeTasks.size() - 1; i >= 0; i--) {
            Task task = scopeTasks.get(i);
            Box box = boxes.get(task.getId());
            if (box == null) {
                continue;
            }
            double p = progressFor(task.getId());
            double scale = taskScale(task.getId());
            if (p < 0.35 && hitsOutPort(task.getId(), box, worldX, worldY)) {
                return new Hit(HitKind.OUT_PORT, task.getId(), null, scope);
            }
            if (hasChildren(task.getId()) && p > 0.35) {
                Underline underline = underlines.get(task.getId());
                if (underline != null
                        && worldX >= underline.x1() - 11.0 * scale
                        && worldX <= underline.x2() + 11.0 * scale
                        && worldY >= box.y - 1.0 * scale
                        && worldY <= underline.y() + 9.0 * scale) {
                    return new Hit(HitKind.ENTRY_HANDLE, task.getId(), null, scope);
                }
            }
            if (hasChildren(task.getId()) && p > 0.15) {
                Hit childHit = hitScope(ScopeKey.child(task.getId()), worldX, worldY);
                if (childHit.kind() != HitKind.NONE) {
                    return childHit;
                }
                if (p > 0.35 && inside(box, worldX, worldY)) {
                    return new Hit(HitKind.EMPTY_INNER, task.getId(), null, scope);
                }
            }
            if (p < 0.25 && hitsCheckbox(task.getId(), box, worldX, worldY)) {
                return new Hit(HitKind.COMPLETE_TOGGLE, task.getId(), null, scope);
            }
            if (inside(box, worldX, worldY)) {
                return new Hit(HitKind.TASK, task.getId(), null, scope);
            }
        }
        return Hit.none();
    }

    private static boolean inside(Box box, double x, double y) {
        return x >= box.x && x <= box.x + box.w && y >= box.y && y <= box.y + box.h;
    }

    private boolean hitsOutPort(long taskId, Box box, double worldX, double worldY) {
        double scale = taskScale(taskId);
        double cardLeft = box.x + (box.w - CARD_W * scale) / 2.0;
        double localX = (worldX - cardLeft) / scale;
        double localY = (worldY - box.y) / scale;
        boolean bottomZone = localX >= 0.0 && localX <= CARD_W
                && localY >= CARD_H - BOTTOM_DRAG_ZONE && localY <= CARD_H + 6.0;
        if (bottomZone) {
            return true;
        }
        double portWorldX = box.x + box.w / 2.0;
        double portWorldY = box.y + box.h;
        return Point2D.distance(worldX, worldY, portWorldX, portWorldY)
                <= PORT_HIT_RADIUS * scale;
    }

    private boolean hitsCheckbox(long taskId, Box box, double worldX, double worldY) {
        double scale = taskScale(taskId);
        double cardLeft = box.x + (box.w - CARD_W * scale) / 2.0;
        double localX = (worldX - cardLeft) / scale;
        double localY = (worldY - box.y) / scale;
        return localX >= 8.0 && localX <= 33.0 && localY >= 29.0 && localY <= 53.0;
    }

    private void toggleTaskCompletion(Long taskId) {
        if (taskId == null) {
            return;
        }
        Task task = tasks.get(taskId);
        if (task == null) {
            return;
        }
        if (hasChildren(taskId)) {
            onStatus.accept("Задача «" + task.getName()
                    + "» завершится автоматически после выполнения всех подзадач");
            repaint();
            return;
        }
        TaskStatus target = task.getStatus() == TaskStatus.DONE ? TaskStatus.TODO : TaskStatus.DONE;
        Long parentId = task.getParentId();
        TaskStatus parentBefore = parentId == null ? null : taskService.findById(parentId)
                .map(Task::getStatus).orElse(null);
        try {
            Task updated = taskService.changeStatus(taskId, target);
            StringBuilder message = new StringBuilder(target == TaskStatus.DONE
                    ? "Задача выполнена: " + updated.getName()
                    : "Задача возвращена в работу: " + updated.getName());
            if (target == TaskStatus.DONE && parentId != null) {
                taskService.findById(parentId)
                        .filter(parent -> parent.getStatus() == TaskStatus.DONE
                                && parentBefore != TaskStatus.DONE)
                        .ifPresent(parent -> message.append(" · родитель «")
                                .append(parent.getName())
                                .append("» завершён автоматически"));
            }
            onStatus.accept(message.toString());
            onDataChanged.run();
        } catch (ValidationException ex) {
            showError(ex.getMessage());
        } catch (DataAccessException ex) {
            log.error("Не удалось изменить статус задачи {}", taskId, ex);
            showError("Ошибка сохранения: " + ex.getMessage());
        }
    }

    private void showError(String message) {
        onStatus.accept(message);
        JOptionPane.showMessageDialog(this, message, "Task Planner", JOptionPane.WARNING_MESSAGE);
    }
}
