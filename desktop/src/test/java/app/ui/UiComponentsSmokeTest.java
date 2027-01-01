package app.ui;

import app.db.DatabaseMigrator;
import app.db.JdbcTransaction;
import app.model.Task;
import app.model.TaskDependency;
import app.model.TaskPosition;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.model.TaskTree;
import app.repository.DependencyRepository;
import app.repository.EntryRepository;
import app.repository.ExitRepository;
import app.repository.JdbcEntryRepository;
import app.repository.JdbcExitRepository;
import app.repository.JdbcDependencyRepository;
import app.repository.JdbcLayoutRepository;
import app.repository.JdbcTaskRepository;
import app.repository.JdbcTreeRepository;
import app.repository.LayoutRepository;
import app.repository.TaskRepository;
import app.repository.TreeRepository;
import app.service.GraphService;
import app.service.TaskService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiComponentsSmokeTest {

    @TempDir
    Path tempDir;

    private record Fixture(
            TaskService taskService,
            GraphService graphService,
            JdbcLayoutRepository layoutRepository,
            JdbcTaskRepository taskRepository
    ) {
    }

    private Fixture fixture(String fileName) {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve(fileName).toAbsolutePath());
        new DatabaseMigrator(dataSource).migrate();

        TaskRepository taskRepository = new JdbcTaskRepository(dataSource);
        DependencyRepository dependencyRepository = new JdbcDependencyRepository(dataSource);
        LayoutRepository layoutRepository = new JdbcLayoutRepository(dataSource);
        TreeRepository treeRepository = new JdbcTreeRepository(dataSource);
        ExitRepository exitRepository = new JdbcExitRepository(dataSource);
        EntryRepository entryRepository = new JdbcEntryRepository(dataSource);
        TaskService taskService = new TaskService(
                taskRepository,
                dependencyRepository,
                layoutRepository,
                treeRepository,
                exitRepository,
                entryRepository,
                new JdbcTransaction(dataSource)
        );
        GraphService graphService = new GraphService(taskRepository, dependencyRepository);
        return new Fixture(
                taskService,
                graphService,
                (JdbcLayoutRepository) layoutRepository,
                (JdbcTaskRepository) taskRepository
        );
    }

    @Test
    void swingComponentsConstructRefreshAndPaintHeadlessly() throws Exception {
        Fixture fixture = fixture("ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();

        TaskTag tag = new TaskTag("Работа", "#3B82F6");
        Task a = taskService.createTask("Первая задача", "Описание", tag, 5, null);
        Task b = taskService.createTask("Вторая задача", "", tag, 8, null);
        Task c = taskService.createTask("Подзадача первой", "Вложенная", tag, 3, null, a.getId());
        Task d = taskService.createTask("Вторая подзадача", "", tag, 2, null, a.getId());
        Task e = taskService.createTask("Глубокая подзадача", "", tag, 1, null, c.getId());
        taskService.addDependency(a.getId(), b.getId());
        taskService.addDependency(c.getId(), d.getId());
        layoutRepository.savePosition(a.getId(), 80, 80);
        layoutRepository.savePosition(b.getId(), 420, 80);
        layoutRepository.savePosition(c.getId(), 24, 24);
        layoutRepository.savePosition(d.getId(), 300, 24);
        layoutRepository.savePosition(e.getId(), 24, 24);

        TaskTree extra = taskService.createTree("Здоровье");
        Task extraTask = taskService.createTask("Бег", "", tag, 4, null, null, extra.id());
        layoutRepository.savePosition(extraTask.getId(), 80, 80);
        TaskTree mainTree = taskService.ensureMainTree();

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();

            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            Rectangle2D mainStart = canvas.treeStartScreenBounds(mainTree.id());
            assertNotNull(mainStart);
            assertTrue(mainStart.getWidth() > 100);
            Rectangle2D extraStart = canvas.treeStartScreenBounds(extra.id());
            assertNotNull(extraStart);
            assertTrue(extraStart.getX() > mainStart.getX());
            assertNotNull(canvas.taskScreenBounds(extraTask.getId()));

            // На масштабе 1 подзадачи свёрнуты; автоматических стрелок от «НАЧАЛА» и вниз нет,
            // остаются только явные зависимости (a → b).
            assertFalse(canvas.isExpanded(a.getId()));
            assertFalse(canvas.isExpanded(c.getId()));
            assertTrue(canvas.lastCompletionArrowStarts().size() >= 1);
            assertTrue(canvas.bottomArrowColors().isEmpty());
            Rectangle2D aBounds = canvas.taskScreenBounds(a.getId());
            Rectangle2D bBounds = canvas.taskScreenBounds(b.getId());
            assertTrue(aBounds.getY() < bBounds.getY());
            assertTrue(Math.abs(aBounds.getCenterX() - bBounds.getCenterX()) < 2.0);

            // Раскрывается только задача в середине экрана; порог первого уровня — половина ширины холста.
            canvas.setZoom(2.1);
            canvas.focusTask(a.getId());
            canvas.snapAnimations();
            assertTrue(canvas.isExpanded(a.getId()));
            assertFalse(canvas.isExpanded(c.getId()));
            paint(canvas);
            assertTrue(canvas.lastCompletionArrowStarts().stream()
                    .anyMatch(point -> point.y < canvas.getHeight()));

            // Подзадачи рисуются масштабом 1/6 от родителя, поэтому следующий порог в 6 раз больше.
            canvas.setZoom(12.2);
            canvas.focusTask(c.getId());
            canvas.snapAnimations();
            canvas.focusTask(c.getId());
            canvas.snapAnimations();
            assertTrue(canvas.isExpanded(a.getId()));
            assertTrue(canvas.isExpanded(c.getId()));
            paint(canvas);
            assertTrue(canvas.newSubtaskPosition(a.getId()) != null);

            canvas.autoLayout();
            paint(canvas);

            ColorPalettePicker picker = new ColorPalettePicker();
            picker.setColorHex("#7AA2F7");
            picker.setSize(260, 36);
            assertEquals("#7AA2F7", picker.getColorHex());
            paint(picker);

            AtomicReference<Long> selectedTree = new AtomicReference<>();
            TaskSidebar sidebar = new TaskSidebar(
                    taskService,
                    graphService,
                    id -> {
                    },
                    new TaskSidebar.TreeActions() {
                        @Override
                        public void selectTree(long treeId) {
                            selectedTree.set(treeId);
                        }

                        @Override
                        public void createTree() {
                        }

                        @Override
                        public void deleteTree(long treeId) {
                        }

                        @Override
                        public void mergeIntoMain(long treeId) {
                        }
                    }
            );
            sidebar.setSize(280, 700);
            sidebar.setSelectedTree(extra.id());
            sidebar.refresh();
            assertEquals(extra.id(), sidebar.getSelectedTreeId());
            paint(sidebar);
            assertNull(selectedTree.get());

            TaskPropertiesPanel properties = new TaskPropertiesPanel(
                    taskService,
                    () -> {
                    },
                    () -> {
                    },
                    message -> {
                    },
                    parentId -> {
                    },
                    taskId -> {
                    },
                    () -> {
                    }
            );
            properties.setVisible(true);
            properties.setSize(336, 800);
            properties.setTask(taskService.findById(a.getId()).orElseThrow());
            paint(properties);
            properties.setTask(taskService.findById(c.getId()).orElseThrow());
            paint(properties);
        });

        assertEquals(new Color(0x6D93D6), OmarchyTheme.START_GLOW);
        assertEquals(new Color(0x7FA4E0), OmarchyTheme.COMPLETION_ARROW);
        assertTrue(OmarchyTheme.TAG_PALETTE.stream().anyMatch(color -> "Янтарь".equals(color.name())));

        TaskPosition aPosition = layoutRepository.findPosition(a.getId()).orElseThrow();
        TaskPosition bPosition = layoutRepository.findPosition(b.getId()).orElseThrow();
        assertTrue(aPosition.y() < bPosition.y());
        assertTrue(layoutRepository.findPosition(c.getId()).isPresent());
        assertTrue(layoutRepository.findPosition(d.getId()).isPresent());
        assertTrue(layoutRepository.findPosition(e.getId()).isPresent());
        assertTrue(layoutRepository.findPosition(extraTask.getId()).isPresent());
    }

    @Test
    void zoomExpansionHandlesClicksCreationAndStartNode() throws Exception {
        Fixture fixture = fixture("nested-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();

        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task parent = taskService.createTask("Родитель", "", tag, 5, null);
        Task child = taskService.createTask("Подзадача", "", tag, 2, null, parent.getId());
        layoutRepository.savePosition(parent.getId(), 80, 80);
        layoutRepository.savePosition(child.getId(), 24, 24);
        TaskTree mainTree = taskService.ensureMainTree();

        AtomicReference<Long> selected = new AtomicReference<>();
        AtomicReference<Long> edited = new AtomicReference<>();
        AtomicReference<Long> createdParent = new AtomicReference<>();
        AtomicReference<Long> createdTree = new AtomicReference<>();
        double[] createdPosition = new double[2];

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    selected::set,
                    new GraphCanvas.NodeCreateHandler() {
                        @Override
                        public void create(Long parentId, double x, double y) {
                            createdParent.set(parentId);
                            createdTree.set(null);
                            createdPosition[0] = x;
                            createdPosition[1] = y;
                        }

                        @Override
                        public void createRoot(long treeId, double x, double y) {
                            createdParent.set(null);
                            createdTree.set(treeId);
                            createdPosition[0] = x;
                            createdPosition[1] = y;
                        }
                    },
                    edited::set,
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            assertFalse(canvas.isExpanded(parent.getId()));
            Rectangle2D parentBounds = canvas.taskScreenBounds(parent.getId());
            assertNotNull(parentBounds);
            click(canvas, parentBounds.getCenterX(), parentBounds.getCenterY());
            assertEquals(parent.getId(), selected.get());

            canvas.setZoom(2.1);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);
            assertTrue(canvas.isExpanded(parent.getId()));

            Rectangle2D childBounds = canvas.taskScreenBounds(child.getId());
            assertNotNull(childBounds);
            click(canvas, childBounds.getCenterX(), childBounds.getCenterY());
            assertEquals(child.getId(), selected.get());

            // Двойной клик по пустому месту внутри раскрытой области подзадач создаёт подзадачу.
            parentBounds = canvas.taskScreenBounds(parent.getId());
            int emptyX = (int) Math.round(parentBounds.getX() + 8);
            int emptyY = (int) Math.round(parentBounds.getMaxY() - 6);
            dispatch(canvas, MouseEvent.MOUSE_CLICKED, emptyX, emptyY, 2);
            assertEquals(parent.getId(), createdParent.get());
            assertTrue(createdPosition[0] > 0 && createdPosition[1] > 0);

            // Двойной клик по «НАЧАЛО» создаёт корневую задачу этого дерева.
            Rectangle2D startBounds = canvas.treeStartScreenBounds(mainTree.id());
            assertNotNull(startBounds);
            dispatch(canvas, MouseEvent.MOUSE_CLICKED,
                    (int) Math.round(startBounds.getCenterX()),
                    (int) Math.round(startBounds.getCenterY()), 2);
            assertNull(createdParent.get());
            assertEquals(mainTree.id(), createdTree.get());
            assertTrue(createdPosition[0] > 0 && createdPosition[1] > 0);

            canvas.setZoom(1.0);
            canvas.snapAnimations();
            assertFalse(canvas.isExpanded(parent.getId()));

            // Двойной клик по карточке открывает редактирование.
            parentBounds = canvas.taskScreenBounds(parent.getId());
            dispatch(canvas, MouseEvent.MOUSE_CLICKED,
                    (int) Math.round(parentBounds.getCenterX()),
                    (int) Math.round(parentBounds.getCenterY()), 2);
            assertEquals(parent.getId(), edited.get());
        });
    }

    @Test
    void dependencyLinkIsDraggedFromBottomCenterToTargetHitbox() throws Exception {
        Fixture fixture = fixture("linking-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task source = taskService.createTask("Источник", "", tag, 5, null);
        Task target = taskService.createTask("Цель", "", tag, 4, null);
        layoutRepository.savePosition(source.getId(), 80, 80);
        layoutRepository.savePosition(target.getId(), 420, 80);

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            Rectangle2D sourceBounds = canvas.taskScreenBounds(source.getId());
            Rectangle2D targetBounds = canvas.taskScreenBounds(target.getId());
            assertNotNull(sourceBounds);
            assertNotNull(targetBounds);
            int fromX = (int) Math.round(sourceBounds.getCenterX());
            int fromY = (int) Math.round(sourceBounds.getMaxY());
            int toX = (int) Math.round(targetBounds.getCenterX());
            int toY = (int) Math.round(targetBounds.getCenterY());
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, fromX, fromY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, toX, toY, 1);
            paint(canvas);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, toX, toY, 1);
            paint(canvas);
        });

        assertTrue(taskService.findAllDependencies().stream()
                .anyMatch(dep -> dep.fromId() == source.getId() && dep.toId() == target.getId()));
    }

    @Test
    void taskCanBeDraggedAndManualPositionPersists() throws Exception {
        Fixture fixture = fixture("drag-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task task = taskService.createTask("Перемещаемая", "", tag, 5, null);
        layoutRepository.savePosition(task.getId(), 80, 80);

        AtomicReference<Rectangle2D> beforeRef = new AtomicReference<>();
        AtomicReference<Rectangle2D> afterDragRef = new AtomicReference<>();
        AtomicReference<Rectangle2D> afterReloadRef = new AtomicReference<>();
        AtomicReference<Point2D.Double> savedManualRef = new AtomicReference<>();

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            Rectangle2D before = canvas.taskScreenBounds(task.getId());
            assertNotNull(before);
            beforeRef.set(before);
            int fromX = (int) Math.round(before.getCenterX());
            int fromY = (int) Math.round(before.getCenterY());
            int dx = (int) Math.round(56.0 * canvas.getZoom());
            int dy = (int) Math.round(40.0 * canvas.getZoom());
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, fromX, fromY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, fromX + dx, fromY + dy, 1);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, fromX + dx, fromY + dy, 1);
            paint(canvas);

            Rectangle2D after = canvas.taskScreenBounds(task.getId());
            assertNotNull(after);
            afterDragRef.set(after);
            savedManualRef.set(layoutRepository.findAllManualPositions().stream()
                    .filter(position -> position.taskId() == task.getId())
                    .map(position -> new Point2D.Double(position.x(), position.y()))
                    .findFirst()
                    .orElseThrow());

            // Ручная позиция сохранена в БД и подхватывается после reloadData.
            canvas.reloadData();
            paint(canvas);
            afterReloadRef.set(canvas.taskScreenBounds(task.getId()));

            // «РАЗЛОЖИТЬ» сбрасывает ручные смещения.
            canvas.autoLayout();
            paint(canvas);
        });

        // Сдвиг притянут к сетке 28×20 (2 клетки по X и 2 по Y).
        assertTrue(Math.abs(afterDragRef.get().getCenterX() - beforeRef.get().getCenterX() - 56.0) < 1.0);
        assertTrue(Math.abs(afterDragRef.get().getCenterY() - beforeRef.get().getCenterY() - 40.0) < 1.0);
        assertNotNull(savedManualRef.get());
        assertEquals(0.0, savedManualRef.get().x / 28.0 - Math.rint(savedManualRef.get().x / 28.0), 1e-6);
        assertEquals(0.0, savedManualRef.get().y / 20.0 - Math.rint(savedManualRef.get().y / 20.0), 1e-6);
        assertNotNull(afterReloadRef.get());
        assertTrue(Math.abs(afterReloadRef.get().getCenterX() - afterDragRef.get().getCenterX()) < 0.5);
        assertTrue(Math.abs(afterReloadRef.get().getCenterY() - afterDragRef.get().getCenterY()) < 0.5);
        assertTrue(layoutRepository.findAllManualPositions().isEmpty());
    }

    @Test
    void outgoingArrowsFromOneTaskUseDistinctStartPorts() throws Exception {
        Fixture fixture = fixture("spread-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task source = taskService.createTask("Источник", "", tag, 5, null);
        Task first = taskService.createTask("Первая", "", tag, 4, null);
        Task second = taskService.createTask("Вторая", "", tag, 3, null);
        taskService.addDependency(source.getId(), first.getId());
        taskService.addDependency(source.getId(), second.getId());
        layoutRepository.savePosition(source.getId(), 80, 80);
        layoutRepository.savePosition(first.getId(), 80, 260);
        layoutRepository.savePosition(second.getId(), 420, 260);

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            List<Point2D.Double> firstStart = canvas.dependencyArrowStartsScreen(source.getId(), first.getId());
            List<Point2D.Double> secondStart = canvas.dependencyArrowStartsScreen(source.getId(), second.getId());
            assertEquals(1, firstStart.size());
            assertEquals(1, secondStart.size());
            assertTrue(Math.abs(firstStart.get(0).x - secondStart.get(0).x) > 2.0,
                    "Исходящие стрелки должны начинаться в разных точках");
        });
    }

    @Test
    void arrowSegmentCanBeDraggedAndManualRoutePersists() throws Exception {
        Fixture fixture = fixture("route-drag-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task source = taskService.createTask("Источник", "", tag, 5, null);
        Task target = taskService.createTask("Цель", "", tag, 4, null);
        taskService.addDependency(source.getId(), target.getId());
        layoutRepository.savePosition(source.getId(), 80, 80);
        layoutRepository.savePosition(target.getId(), 420, 300);

        AtomicReference<List<Point2D.Double>> beforeRef = new AtomicReference<>();
        AtomicReference<List<Point2D.Double>> afterRef = new AtomicReference<>();

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 700);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            List<Point2D.Double> before = canvas.dependencyArrowRouteScreen(source.getId(), target.getId());
            beforeRef.set(before);
            assertTrue(before.size() >= 2);
            int segment = -1;
            double bestLength = 0.0;
            for (int i = 0; i < before.size() - 1; i++) {
                double length = before.get(i).distance(before.get(i + 1));
                if (length > bestLength) {
                    bestLength = length;
                    segment = i;
                }
            }
            assertTrue(segment >= 0 && bestLength > 20.0);
            Point2D.Double a = before.get(segment);
            Point2D.Double b = before.get(segment + 1);
            int x = (int) Math.round((a.x + b.x) / 2.0);
            int y = (int) Math.round((a.y + b.y) / 2.0);
            boolean horizontal = Math.abs(b.x - a.x) >= Math.abs(b.y - a.y);
            int dragX = horizontal ? x : x + 36;
            int dragY = horizontal ? y + 36 : y;
            paint(canvas);
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, x, y, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, dragX, dragY, 1);
            paint(canvas);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, dragX, dragY, 1);
            paint(canvas);

            canvas.reloadData();
            paint(canvas);
            List<Point2D.Double> after = canvas.dependencyArrowRouteScreen(source.getId(), target.getId());
            afterRef.set(after);
        });

        assertFalse(layoutRepository.findAllArrowRoutes().isEmpty());
        assertFalse(beforeRef.get().equals(afterRef.get()),
                "После перетаскивания сегмента маршрут стрелки должен измениться");
    }

    @Test
    void arrowTargetCanBeChangedByDraggingArrowToAnotherTask() throws Exception {
        Fixture fixture = fixture("retarget-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task source = taskService.createTask("Источник", "", tag, 5, null);
        Task oldTarget = taskService.createTask("Старая цель", "", tag, 4, null);
        Task newTarget = taskService.createTask("Новая цель", "", tag, 3, null);
        taskService.addDependency(source.getId(), oldTarget.getId());

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            // Захватываем наконечник стрелки у верхней грани старой цели.
            Rectangle2D oldBounds = canvas.taskScreenBounds(oldTarget.getId());
            Rectangle2D newBounds = canvas.taskScreenBounds(newTarget.getId());
            assertNotNull(oldBounds);
            assertNotNull(newBounds);
            assertFalse(canvas.dependencyArrowStartsScreen(source.getId(), oldTarget.getId()).isEmpty());
            int arrowX = (int) Math.round(oldBounds.getCenterX());
            int arrowY = (int) Math.round(oldBounds.getMinY());
            int targetX = (int) Math.round(newBounds.getCenterX());
            int targetY = (int) Math.round(newBounds.getCenterY());
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, arrowX, arrowY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, targetX, targetY, 1);
            paint(canvas);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, targetX, targetY, 1);
            canvas.reloadData();
            paint(canvas);

            assertTrue(canvas.dependencyArrowStartsScreen(source.getId(), oldTarget.getId()).isEmpty());
            assertFalse(canvas.dependencyArrowStartsScreen(source.getId(), newTarget.getId()).isEmpty());
        });

        List<TaskDependency> deps = taskService.findAllDependencies();
        assertTrue(deps.stream().noneMatch(dep ->
                dep.fromId() == source.getId() && dep.toId() == oldTarget.getId()));
        assertTrue(deps.stream().anyMatch(dep ->
                dep.fromId() == source.getId() && dep.toId() == newTarget.getId()));
    }

    @Test
    void completionArrowStartsFromLastSubtask() throws Exception {
        Fixture fixture = fixture("last-subtask.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task parent = taskService.createTask("Родитель", "", tag, 5, null);
        Task first = taskService.createTask("Первая", "", tag, 4, null, parent.getId());
        Task last = taskService.createTask("Последняя", "", tag, 3, null, parent.getId());
        Task next = taskService.createTask("Следующая", "", tag, 2, null);
        taskService.addDependency(first.getId(), last.getId());
        taskService.addDependency(parent.getId(), next.getId());

        AtomicReference<Point2D.Double> startRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            canvas.setZoom(2.1);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);

            assertTrue(canvas.isExpanded(parent.getId()));
            List<Point2D.Double> starts =
                    canvas.dependencyArrowStartsScreen(parent.getId(), next.getId());
            assertEquals(1, starts.size());
            startRef.set(starts.get(0));
            Rectangle2D lastBounds = canvas.taskScreenBounds(last.getId());
            assertNotNull(lastBounds);
            assertEquals(lastBounds.getCenterX(), startRef.get().x, 0.5);
            assertEquals(lastBounds.getMaxY(), startRef.get().y, 0.5);
        });
        assertNotNull(startRef.get());
    }

    @Test
    void completionArrowsStartFromAllLastSubtasksWhenBranching() throws Exception {
        Fixture fixture = fixture("last-subtasks.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task parent = taskService.createTask("Родитель", "", tag, 5, null);
        Task root = taskService.createTask("Начало ветки", "", tag, 4, null, parent.getId());
        Task branchA = taskService.createTask("Ветка A", "", tag, 3, null, parent.getId());
        Task branchB = taskService.createTask("Ветка B", "", tag, 2, null, parent.getId());
        Task next = taskService.createTask("Следующая", "", tag, 1, null);
        taskService.addDependency(root.getId(), branchA.getId());
        taskService.addDependency(root.getId(), branchB.getId());
        taskService.addDependency(parent.getId(), next.getId());

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            canvas.setZoom(2.1);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);

            assertTrue(canvas.isExpanded(parent.getId()));
            List<Point2D.Double> starts =
                    canvas.dependencyArrowStartsScreen(parent.getId(), next.getId());
            assertEquals(2, starts.size());
            for (Task branch : List.of(branchA, branchB)) {
                Rectangle2D bounds = canvas.taskScreenBounds(branch.getId());
                assertNotNull(bounds);
                assertTrue(starts.stream().anyMatch(point ->
                        Math.abs(point.x - bounds.getCenterX()) < 0.5
                                && Math.abs(point.y - bounds.getMaxY()) < 0.5));
            }
        });
    }

    @Test
    void convergingPathsGetDistinctPortsAndOptionalLinkIsDashed() throws Exception {
        Fixture fixture = fixture("convergence-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task start = taskService.createTask("Старт", "", tag, 5, null);
        Task branchA = taskService.createTask("Ветка A", "", tag, 4, null);
        Task branchB = taskService.createTask("Ветка B", "", tag, 3, null);
        Task finish = taskService.createTask("Финал", "", tag, 2, null);
        taskService.addDependency(start.getId(), branchA.getId());
        taskService.addDependency(start.getId(), branchB.getId());
        taskService.addDependency(branchA.getId(), finish.getId());
        taskService.addDependency(branchB.getId(), finish.getId());
        taskService.addOptionalDependency(start.getId(), finish.getId());

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(1100, 780);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            List<Point2D.Double> endsA =
                    canvas.dependencyArrowEndsScreen(branchA.getId(), finish.getId());
            List<Point2D.Double> endsB =
                    canvas.dependencyArrowEndsScreen(branchB.getId(), finish.getId());
            List<Point2D.Double> endsOptional =
                    canvas.dependencyArrowEndsScreen(start.getId(), finish.getId());
            assertEquals(1, endsA.size());
            assertEquals(1, endsB.size());
            assertEquals(1, endsOptional.size());

            Rectangle2D finishBounds = canvas.taskScreenBounds(finish.getId());
            assertNotNull(finishBounds);
            for (Point2D.Double end : List.of(endsA.get(0), endsB.get(0), endsOptional.get(0))) {
                assertEquals(finishBounds.getMinY(), end.y, 1.5);
                assertTrue(end.x > finishBounds.getMinX() && end.x < finishBounds.getMaxX());
            }
            assertTrue(Math.abs(endsA.get(0).x - endsB.get(0).x) > 10.0);
            assertTrue(Math.abs(endsA.get(0).x - endsOptional.get(0).x) > 10.0);
            assertTrue(Math.abs(endsB.get(0).x - endsOptional.get(0).x) > 10.0);

            assertTrue(canvas.dependencyArrowDashed(start.getId(), finish.getId()));
            assertFalse(canvas.dependencyArrowDashed(branchA.getId(), finish.getId()));
            assertFalse(canvas.dependencyArrowDashed(branchB.getId(), finish.getId()));
        });
    }

    @Test
    void longOptionalEdgeDetoursAroundIntermediateCard() throws Exception {
        Fixture fixture = fixture("detour-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task first = taskService.createTask("Черновик", "", tag, 5, null);
        Task middle = taskService.createTask("Согласование", "", tag, 4, null);
        Task last = taskService.createTask("Публикация", "", tag, 3, null);
        taskService.addDependency(first.getId(), middle.getId());
        taskService.addDependency(middle.getId(), last.getId());
        taskService.addOptionalDependency(first.getId(), last.getId());

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(1000, 720);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            Rectangle2D middleBounds = canvas.taskScreenBounds(middle.getId());
            assertNotNull(middleBounds);
            List<List<Point2D.Double>> routes =
                    canvas.dependencyRoutesScreen(first.getId(), last.getId());
            assertEquals(1, routes.size());
            List<Point2D.Double> route = routes.get(0);
            assertTrue(route.size() >= 4);
            // Пунктирный обход не пересекает внутренность промежуточной карточки.
            for (int i = 0; i < route.size() - 1; i++) {
                assertFalse(segmentCrossesInterior(
                                route.get(i), route.get(i + 1), middleBounds),
                        "Сегмент маршрута проходит сквозь промежуточную карточку");
            }
            assertTrue(canvas.dependencyArrowDashed(first.getId(), last.getId()));
        });
    }

    private static boolean segmentCrossesInterior(
            Point2D.Double a, Point2D.Double b, Rectangle2D bounds) {
        double left = bounds.getMinX() + 1.0;
        double right = bounds.getMaxX() - 1.0;
        double top = bounds.getMinY() + 1.0;
        double bottom = bounds.getMaxY() - 1.0;
        return Math.max(a.x, b.x) > left
                && Math.min(a.x, b.x) < right
                && Math.max(a.y, b.y) > top
                && Math.min(a.y, b.y) < bottom;
    }

    @Test
    void optionalDependencyIsCreatedWithShiftDragAndStaysDashedWhenRetargeted() throws Exception {
        Fixture fixture = fixture("optional-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task source = taskService.createTask("Источник", "", tag, 5, null);
        Task target = taskService.createTask("Старая цель", "", tag, 4, null);
        Task newTarget = taskService.createTask("Новая цель", "", tag, 3, null);

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(1000, 640);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            Rectangle2D sourceBounds = canvas.taskScreenBounds(source.getId());
            Rectangle2D targetBounds = canvas.taskScreenBounds(target.getId());
            assertNotNull(sourceBounds);
            assertNotNull(targetBounds);
            int fromX = (int) Math.round(sourceBounds.getCenterX());
            int fromY = (int) Math.round(sourceBounds.getMaxY());
            int toX = (int) Math.round(targetBounds.getCenterX());
            int toY = (int) Math.round(targetBounds.getCenterY());
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, fromX, fromY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, toX, toY, 1);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, toX, toY, 1, InputEvent.SHIFT_DOWN_MASK);
            canvas.reloadData();
            paint(canvas);

            TaskDependency created = taskService.findAllDependencies().stream()
                    .filter(dep -> dep.fromId() == source.getId() && dep.toId() == target.getId())
                    .findFirst()
                    .orElseThrow();
            assertTrue(created.optional());
            assertTrue(canvas.dependencyArrowDashed(source.getId(), target.getId()));

            List<Point2D.Double> ends =
                    canvas.dependencyArrowEndsScreen(source.getId(), target.getId());
            assertEquals(1, ends.size());
            Rectangle2D newBounds = canvas.taskScreenBounds(newTarget.getId());
            assertNotNull(newBounds);
            int arrowX = (int) Math.round(ends.get(0).x);
            int arrowY = (int) Math.round(ends.get(0).y);
            int newX = (int) Math.round(newBounds.getCenterX());
            int newY = (int) Math.round(newBounds.getCenterY());
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, arrowX, arrowY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, newX, newY, 1);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, newX, newY, 1);
            canvas.reloadData();
            paint(canvas);
        });

        List<TaskDependency> deps = taskService.findAllDependencies();
        assertTrue(deps.stream().noneMatch(dep ->
                dep.fromId() == source.getId() && dep.toId() == target.getId()));
        assertTrue(deps.stream().anyMatch(dep ->
                dep.fromId() == source.getId()
                        && dep.toId() == newTarget.getId()
                        && dep.optional()));
        assertTrue(deps.stream().filter(dep ->
                dep.fromId() == source.getId() && dep.toId() == newTarget.getId())
                .allMatch(TaskDependency::optional));
    }

    @Test
    void arrowsTurnGreenOnlyAfterFullNestedCompletion() throws Exception {
        Fixture fixture = fixture("nested-colors-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task parent = taskService.createTask("Родитель", "", tag, 5, null);
        Task first = taskService.createTask("Первая", "", tag, 4, null, parent.getId());
        Task last = taskService.createTask("Последняя", "", tag, 3, null, parent.getId());
        Task next = taskService.createTask("Следующая", "", tag, 2, null);
        taskService.addDependency(first.getId(), last.getId());
        taskService.addDependency(parent.getId(), next.getId());
        taskService.addExit(last.getId());

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(1000, 720);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            // Пока ничего не выполнено, стрелка к следующей задаче красноватая.
            assertEquals(GraphCanvas.pendingDependencyColor(),
                    canvas.dependencyArrowColor(parent.getId(), next.getId()));

            taskService.changeStatus(first.getId(), TaskStatus.DONE);
            canvas.reloadData();
            canvas.setZoom(2.4);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);
            assertTrue(canvas.isExpanded(parent.getId()));

            // Первая подзадача выполнена: связь с последней зелёная, но родитель
            // ещё не завершён, стрелка к следующей задаче красная, а стрелка выхода
            // из подгруппы (вниз) пока не зелёная.
            assertEquals(OmarchyTheme.GREEN,
                    canvas.dependencyArrowColor(first.getId(), last.getId()));
            assertEquals(GraphCanvas.pendingDependencyColor(),
                    canvas.dependencyArrowColor(parent.getId(), next.getId()));
            assertEquals(List.of(GraphCanvas.pendingCompletionColor()),
                    canvas.bottomArrowColors());

            // Последняя подзадача делает зелёной стрелку выхода, и только тогда
            // родитель автоматически завершается, а стрелка к следующей задаче зеленеет.
            taskService.changeStatus(last.getId(), TaskStatus.DONE);
            assertEquals(TaskStatus.DONE,
                    taskService.findById(parent.getId()).orElseThrow().getStatus());
            canvas.reloadData();
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);
            assertEquals(OmarchyTheme.GREEN,
                    canvas.dependencyArrowColor(parent.getId(), next.getId()));
            assertEquals(List.of(OmarchyTheme.GREEN),
                    canvas.bottomArrowColors());
        });
    }

    @Test
    void andOrArrowsShowPerSourceStatusAndGateBadgeShowsCondition() throws Exception {
        Fixture fixture = fixture("alternative-colors-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task altA = taskService.createTask("Путь A", "", tag, 5, null);
        Task altB = taskService.createTask("Путь B", "", tag, 4, null);
        Task required = taskService.createTask("Обязательный этап", "", tag, 4, null);
        Task target = taskService.createTask("Цель", "", tag, 3, null);
        taskService.addAlternativeDependency(altA.getId(), target.getId());
        taskService.addAlternativeDependency(altB.getId(), target.getId());
        taskService.addDependency(required.getId(), target.getId());

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(1000, 720);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            assertTrue(canvas.dependencyArrowDashDot(altA.getId(), target.getId()));
            assertTrue(canvas.dependencyArrowDashDot(altB.getId(), target.getId()));
            assertTrue(canvas.dependencyArrowDashed(altA.getId(), target.getId()));
            assertFalse(canvas.dependencyArrowDashDot(required.getId(), target.getId()));
            assertFalse(canvas.dependencyArrowDashed(required.getId(), target.getId()));
            assertEquals(GraphCanvas.pendingDependencyColor(),
                    canvas.dependencyArrowColor(altA.getId(), target.getId()));
            assertEquals(GraphCanvas.pendingDependencyColor(),
                    canvas.dependencyArrowColor(altB.getId(), target.getId()));
            assertEquals(GraphCanvas.pendingDependencyColor(),
                    canvas.dependencyArrowColor(required.getId(), target.getId()));
            assertEquals("И 0/1 · ИЛИ 0/2", canvas.gateBadgeText(target.getId()));
            assertFalse(canvas.gateSatisfied(target.getId()));

            taskService.changeStatus(altA.getId(), TaskStatus.DONE);
            canvas.reloadData();
            paint(canvas);

            // Выполненный альтернативный путь зелёный, невыполненный остаётся красноватым:
            // по стрелкам видно, какие задачи уже выполнены, а какие ещё нет.
            assertEquals(OmarchyTheme.GREEN,
                    canvas.dependencyArrowColor(altA.getId(), target.getId()));
            assertEquals(GraphCanvas.pendingDependencyColor(),
                    canvas.dependencyArrowColor(altB.getId(), target.getId()));
            assertTrue(canvas.dependencyArrowDashDot(altA.getId(), target.getId()));
            assertTrue(canvas.dependencyArrowDashDot(altB.getId(), target.getId()));
            // ИЛИ-группа удовлетворена, но обязательный этап ещё не выполнен.
            assertEquals("И 0/1 · ИЛИ 1/2", canvas.gateBadgeText(target.getId()));
            assertFalse(canvas.gateSatisfied(target.getId()));
            assertTrue(graphService.isBlocked(target.getId()));
            assertEquals(GraphCanvas.pendingDependencyColor(),
                    canvas.dependencyArrowColor(required.getId(), target.getId()));

            taskService.changeStatus(required.getId(), TaskStatus.DONE);
            canvas.reloadData();
            paint(canvas);

            // Выполнен и обязательный этап: условие цели выполнено, но ветка B всё ещё не выполнена.
            assertEquals(OmarchyTheme.GREEN,
                    canvas.dependencyArrowColor(required.getId(), target.getId()));
            assertEquals(OmarchyTheme.GREEN,
                    canvas.dependencyArrowColor(altA.getId(), target.getId()));
            assertEquals(GraphCanvas.pendingDependencyColor(),
                    canvas.dependencyArrowColor(altB.getId(), target.getId()));
            assertEquals("И 1/1 · ИЛИ 1/2", canvas.gateBadgeText(target.getId()));
            assertTrue(canvas.gateSatisfied(target.getId()));
            assertFalse(graphService.isBlocked(target.getId()));
        });
    }

    @Test
    void quickCheckboxCompletesLeafTaskAndUnlocksNextTask() throws Exception {
        Fixture fixture = fixture("quick-checkbox-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Дом", "#D49A63");
        Task first = taskService.createTask("Купить продукты", "", tag, 5, null);
        Task second = taskService.createTask("Приготовить ужин", "", tag, 4, null);
        taskService.addDependency(first.getId(), second.getId());

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(1000, 640);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            assertTrue(graphService.isBlocked(second.getId()));
            assertEquals(GraphCanvas.pendingDependencyColor(),
                    canvas.dependencyArrowColor(first.getId(), second.getId()));
            Point2D.Double firstCheckbox = canvas.checkboxCenterScreen(first.getId());
            assertNotNull(firstCheckbox);

            // Простая отметка на карточке выполняет задачу без подзадач.
            dispatch(canvas, MouseEvent.MOUSE_PRESSED,
                    (int) Math.round(firstCheckbox.x), (int) Math.round(firstCheckbox.y), 1);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED,
                    (int) Math.round(firstCheckbox.x), (int) Math.round(firstCheckbox.y), 1);
            canvas.reloadData();
            paint(canvas);
            assertEquals(TaskStatus.DONE,
                    taskService.findById(first.getId()).orElseThrow().getStatus());
            assertEquals(OmarchyTheme.GREEN,
                    canvas.dependencyArrowColor(first.getId(), second.getId()));
            assertFalse(graphService.isBlocked(second.getId()));

            // Следующая задача теперь тоже отмечается простым кликом по чекбоксу.
            Point2D.Double secondCheckbox = canvas.checkboxCenterScreen(second.getId());
            assertNotNull(secondCheckbox);
            dispatch(canvas, MouseEvent.MOUSE_PRESSED,
                    (int) Math.round(secondCheckbox.x), (int) Math.round(secondCheckbox.y), 1);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED,
                    (int) Math.round(secondCheckbox.x), (int) Math.round(secondCheckbox.y), 1);
            canvas.reloadData();
            paint(canvas);
            assertEquals(TaskStatus.DONE,
                    taskService.findById(second.getId()).orElseThrow().getStatus());
            assertTrue(canvas.bottomArrowColors().stream().allMatch(OmarchyTheme.GREEN::equals));
        });
    }

    @Test
    void alternativeDependencyIsCreatedWithAltDragAndStaysDashDotWhenRetargeted() throws Exception {
        Fixture fixture = fixture("alternative-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task source = taskService.createTask("Источник", "", tag, 5, null);
        Task oldTarget = taskService.createTask("Старая цель", "", tag, 4, null);
        Task newTarget = taskService.createTask("Новая цель", "", tag, 3, null);

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(1000, 640);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            Rectangle2D sourceBounds = canvas.taskScreenBounds(source.getId());
            Rectangle2D targetBounds = canvas.taskScreenBounds(oldTarget.getId());
            assertNotNull(sourceBounds);
            assertNotNull(targetBounds);
            int fromX = (int) Math.round(sourceBounds.getCenterX());
            int fromY = (int) Math.round(sourceBounds.getMaxY());
            int toX = (int) Math.round(targetBounds.getCenterX());
            int toY = (int) Math.round(targetBounds.getCenterY());
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, fromX, fromY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, toX, toY, 1);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, toX, toY, 1,
                    InputEvent.ALT_DOWN_MASK);
            canvas.reloadData();
            paint(canvas);

            TaskDependency created = taskService.findAllDependencies().stream()
                    .filter(dep -> dep.fromId() == source.getId() && dep.toId() == oldTarget.getId())
                    .findFirst()
                    .orElseThrow();
            assertTrue(created.alternative());
            assertTrue(canvas.dependencyArrowDashDot(source.getId(), oldTarget.getId()));
            assertTrue(canvas.dependencyArrowDashed(source.getId(), oldTarget.getId()));

            List<Point2D.Double> ends =
                    canvas.dependencyArrowEndsScreen(source.getId(), oldTarget.getId());
            assertEquals(1, ends.size());
            Rectangle2D newBounds = canvas.taskScreenBounds(newTarget.getId());
            assertNotNull(newBounds);
            int arrowX = (int) Math.round(ends.get(0).x);
            int arrowY = (int) Math.round(ends.get(0).y);
            int newX = (int) Math.round(newBounds.getCenterX());
            int newY = (int) Math.round(newBounds.getCenterY());
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, arrowX, arrowY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, newX, newY, 1);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, newX, newY, 1);
            canvas.reloadData();
            paint(canvas);

            assertTrue(canvas.dependencyArrowStartsScreen(source.getId(), oldTarget.getId()).isEmpty());
            assertFalse(canvas.dependencyArrowStartsScreen(source.getId(), newTarget.getId()).isEmpty());
            assertTrue(canvas.dependencyArrowDashDot(source.getId(), newTarget.getId()));
        });

        List<TaskDependency> deps = taskService.findAllDependencies();
        assertTrue(deps.stream().noneMatch(dep ->
                dep.fromId() == source.getId() && dep.toId() == oldTarget.getId()));
        assertTrue(deps.stream().anyMatch(dep ->
                dep.fromId() == source.getId()
                        && dep.toId() == newTarget.getId()
                        && dep.alternative()));
    }

    @Test
    void propertiesPanelShowsAlternativeDependencyAndCyclesKindToOptional() throws Exception {
        Fixture fixture = fixture("properties-kind-ui.db");
        TaskService taskService = fixture.taskService();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task a = taskService.createTask("A", "", tag, 5, null);
        Task b = taskService.createTask("B", "", tag, 4, null);
        taskService.addAlternativeDependency(a.getId(), b.getId());
        AtomicInteger changes = new AtomicInteger();

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            TaskPropertiesPanel properties = new TaskPropertiesPanel(
                    taskService,
                    changes::incrementAndGet,
                    () -> {
                    },
                    message -> {
                    },
                    parentId -> {
                    },
                    taskId -> {
                    },
                    () -> {
                    }
            );
            properties.setVisible(true);
            properties.setSize(336, 800);
            properties.setTask(taskService.findById(a.getId()).orElseThrow());
            paint(properties);

            List<String> labels = findComponents(properties, JLabel.class).stream()
                    .map(JLabel::getText)
                    .filter(text -> text != null)
                    .toList();
            assertTrue(labels.stream().anyMatch(text -> text.contains("ИЛИ")));
            JButton toggle = findComponents(properties, JButton.class).stream()
                    .filter(button -> "◐".equals(button.getText()))
                    .findFirst()
                    .orElseThrow();
            assertTrue(toggle.getToolTipText().contains("Необязательная"));

            // Нажатие циклически переключает ◐ (ИЛИ) → ○ (необязательная).
            toggle.doClick();
        });
        assertEquals(1, changes.get());
        assertTrue(taskService.findAllDependencies().get(0).optional());
    }

    @Test
    void propertiesPanelQuickCompleteTogglesLeafAndIsDisabledForParent() throws Exception {
        Fixture fixture = fixture("properties-quick-ui.db");
        TaskService taskService = fixture.taskService();
        TaskTag tag = new TaskTag("Дом", "#D49A63");
        Task leaf = taskService.createTask("Полить цветы", "", tag, 4, null);
        Task parent = taskService.createTask("Уборка", "", tag, 5, null);
        taskService.createTask("Пропылесосить", "", tag, 3, null, parent.getId());
        AtomicInteger changes = new AtomicInteger();
        List<String> statuses = new ArrayList<>();

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            TaskPropertiesPanel properties = new TaskPropertiesPanel(
                    taskService,
                    changes::incrementAndGet,
                    () -> {
                    },
                    statuses::add,
                    parentId -> {
                    },
                    taskId -> {
                    },
                    () -> {
                    }
            );
            properties.setVisible(true);
            properties.setSize(336, 900);

            properties.setTask(taskService.findById(leaf.getId()).orElseThrow());
            paint(properties);
            JButton quick = findComponents(properties, JButton.class).stream()
                    .filter(button -> button.getText().contains("ОТМЕТИТЬ ВЫПОЛНЕННОЙ"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(quick.isEnabled());
            quick.doClick();
            assertEquals(1, changes.get());
            assertEquals(TaskStatus.DONE,
                    taskService.findById(leaf.getId()).orElseThrow().getStatus());

            properties.setTask(taskService.findById(leaf.getId()).orElseThrow());
            JButton revert = findComponents(properties, JButton.class).stream()
                    .filter(button -> button.getText().contains("ВЕРНУТЬ В РАБОТУ"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(revert.isEnabled());
            revert.doClick();
            assertEquals(2, changes.get());
            assertEquals(TaskStatus.TODO,
                    taskService.findById(leaf.getId()).orElseThrow().getStatus());

            properties.setTask(taskService.findById(parent.getId()).orElseThrow());
            JButton parentQuick = findComponents(properties, JButton.class).stream()
                    .filter(button -> button.getText().contains("ЗЕЛЁНОЙ СТРЕЛКИ ВЫХОДА"))
                    .findFirst()
                    .orElseThrow();
            assertFalse(parentQuick.isEnabled());
            assertTrue(statuses.stream().anyMatch(text -> text.contains("выполнена")));
        });
    }

    @Test
    void doubleClickCreatesTaskInDeepestOpenSubgroupWithoutAutoArrows() throws Exception {
        Fixture fixture = fixture("creation-context-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task parent = taskService.createTask("Родитель", "", tag, 5, null);
        Task child = taskService.createTask("Открытая подгруппа", "", tag, 4, null, parent.getId());
        Task grandchild = taskService.createTask("Глубокая задача", "", tag, 3, null, child.getId());

        AtomicReference<Long> createdParent = new AtomicReference<>();
        AtomicReference<Task> created = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                        createdParent.set(parentId);
                        created.set(taskService.createTask(
                                "Созданная двойным кликом", "", tag, 2, null, parentId, null));
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 620);
            canvas.reloadData();
            canvas.resetView();

            canvas.setZoom(2.1);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);
            assertTrue(canvas.isExpanded(parent.getId()));

            canvas.setZoom(13.0);
            canvas.focusTask(child.getId());
            canvas.snapAnimations();
            paint(canvas);
            assertTrue(canvas.isExpanded(child.getId()));
            assertEquals(child.getId(), canvas.creationParentId());

            dispatch(canvas, MouseEvent.MOUSE_CLICKED, 12, canvas.getHeight() - 12, 2);

            assertEquals(child.getId(), createdParent.get());
            assertNotNull(created.get());
            assertEquals(child.getId(), created.get().getParentId());
            assertTrue(canvas.lastCompletionArrowStarts().isEmpty());
            assertTrue(canvas.bottomArrowColors().isEmpty());
        });
        assertEquals(child.getId(),
                taskService.findById(created.get().getId()).orElseThrow().getParentId());
        assertNotNull(grandchild.getId());
    }

    @Test
    void draggingSubtaskToBottomCreatesExitAndCompletesParentOnlyWhenGreen() throws Exception {
        Fixture fixture = fixture("exit-drag-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task parent = taskService.createTask("Родитель", "", tag, 5, null);
        Task child = taskService.createTask("Последняя подзадача", "", tag, 4, null, parent.getId());

        AtomicReference<GraphCanvas> canvasRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvasRef.set(canvas);
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            canvas.setZoom(2.1);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);
            assertTrue(canvas.isExpanded(parent.getId()));

            Rectangle2D childBounds = canvas.taskScreenBounds(child.getId());
            assertNotNull(childBounds);
            int fromX = (int) Math.round(childBounds.getCenterX());
            int fromY = (int) Math.round(childBounds.getMaxY());
            int toX = canvas.getWidth() - 12;
            int toY = canvas.getHeight() - 10;
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, fromX, fromY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, toX, toY, 1);
            paint(canvas);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, toX, toY, 1);
            paint(canvas);

            assertTrue(taskService.findExitTaskIds().contains(child.getId()));
            assertEquals(TaskStatus.TODO,
                    taskService.findById(parent.getId()).orElseThrow().getStatus());

            canvas.reloadData();
            canvas.setZoom(2.1);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);
            assertEquals(List.of(GraphCanvas.pendingCompletionColor()),
                    canvas.bottomArrowColors());
        });

        taskService.changeStatus(child.getId(), TaskStatus.DONE);
        assertEquals(TaskStatus.DONE,
                taskService.findById(parent.getId()).orElseThrow().getStatus());

        SwingUtilities.invokeAndWait(() -> {
            GraphCanvas canvas = canvasRef.get();
            canvas.reloadData();
            canvas.setZoom(2.1);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);
            assertEquals(List.of(OmarchyTheme.GREEN), canvas.bottomArrowColors());
        });
    }

    @Test
    void parentTitleDragCreatesEntryLineStartingFromUnderline() throws Exception {
        Fixture fixture = fixture("entry-line-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task parent = taskService.createTask("Родительская задача", "", tag, 5, null);
        Task first = taskService.createTask("Первая подзадача", "", tag, 4, null, parent.getId());
        Task second = taskService.createTask("Вторая подзадача", "", tag, 3, null, parent.getId());

        AtomicReference<Point2D.Double> expectedStart = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            canvas.setZoom(2.1);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);
            assertTrue(canvas.isExpanded(parent.getId()));

            Rectangle2D parentBounds = canvas.taskScreenBounds(parent.getId());
            Rectangle2D childBounds = canvas.taskScreenBounds(first.getId());
            assertNotNull(parentBounds);
            assertNotNull(childBounds);
            int fromX = (int) Math.round(parentBounds.getCenterX() - 30.0 * canvas.getZoom());
            int fromY = (int) Math.round(parentBounds.getMinY() + 12.0 * canvas.getZoom());
            int toX = (int) Math.round(childBounds.getCenterX());
            int toY = (int) Math.round(childBounds.getCenterY());
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, fromX, fromY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, toX, toY, 1);
            paint(canvas);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, toX, toY, 1);

            canvas.reloadData();
            canvas.setZoom(2.1);
            canvas.focusTask(parent.getId());
            canvas.snapAnimations();
            paint(canvas);
            Rectangle2D underlineOwner = canvas.taskScreenBounds(parent.getId());
            assertNotNull(underlineOwner);
            expectedStart.set(new Point2D.Double(
                    underlineOwner.getCenterX(),
                    underlineOwner.getMinY() + 23.0 * canvas.getZoom()));
            List<Point2D.Double> starts = canvas.entryArrowStartsScreen(parent.getId(), first.getId());
            assertEquals(1, starts.size());
            assertEquals(expectedStart.get().x, starts.get(0).x, 1.0);
            assertEquals(expectedStart.get().y, starts.get(0).y, 1.0);
        });

        assertTrue(taskService.findAllEntries().stream()
                .anyMatch(entry -> entry.parentId() == parent.getId() && entry.taskId() == first.getId()));
        assertTrue(taskService.findAllEntries().stream()
                .noneMatch(entry -> entry.parentId() == parent.getId() && entry.taskId() == second.getId()));
        assertTrue(taskService.findAllDependencies().isEmpty());
        assertEquals(TaskStatus.TODO, taskService.findById(first.getId()).orElseThrow().getStatus());
    }

    @Test
    void bottomGripZoneOfWholeCardStartsDependencyWithoutMovingTask() throws Exception {
        Fixture fixture = fixture("bottom-zone-ui.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        JdbcLayoutRepository layoutRepository = fixture.layoutRepository();
        TaskTag tag = new TaskTag("Работа", "#7AA2F7");
        Task source = taskService.createTask("Источник", "", tag, 5, null);
        Task target = taskService.createTask("Цель", "", tag, 4, null);
        layoutRepository.savePosition(source.getId(), 80, 80);
        layoutRepository.savePosition(target.getId(), 420, 80);

        AtomicReference<Rectangle2D> beforeRef = new AtomicReference<>();
        AtomicReference<Rectangle2D> afterRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            GraphCanvas canvas = new GraphCanvas(
                    taskService,
                    graphService,
                    layoutRepository,
                    () -> {
                    },
                    id -> {
                    },
                    (parentId, x, y) -> {
                    },
                    id -> {
                    },
                    message -> {
                    }
            );
            canvas.setSize(900, 600);
            canvas.reloadData();
            canvas.resetView();
            paint(canvas);

            Rectangle2D sourceBounds = canvas.taskScreenBounds(source.getId());
            Rectangle2D targetBounds = canvas.taskScreenBounds(target.getId());
            assertNotNull(sourceBounds);
            assertNotNull(targetBounds);
            beforeRef.set(sourceBounds);
            int fromX = (int) Math.round(sourceBounds.getMinX() + 8.0 * canvas.getZoom());
            int fromY = (int) Math.round(sourceBounds.getMaxY() - 4.0 * canvas.getZoom());
            int toX = (int) Math.round(targetBounds.getCenterX());
            int toY = (int) Math.round(targetBounds.getCenterY());
            dispatch(canvas, MouseEvent.MOUSE_PRESSED, fromX, fromY, 1);
            dispatch(canvas, MouseEvent.MOUSE_DRAGGED, toX, toY, 1);
            dispatch(canvas, MouseEvent.MOUSE_RELEASED, toX, toY, 1);
            paint(canvas);
            afterRef.set(canvas.taskScreenBounds(source.getId()));
        });

        assertTrue(taskService.findAllDependencies().stream()
                .anyMatch(dep -> dep.fromId() == source.getId() && dep.toId() == target.getId()));
        assertTrue(layoutRepository.findAllManualPositions().isEmpty());
        assertTrue(Math.abs(beforeRef.get().getCenterX() - afterRef.get().getCenterX()) < 0.5);
        assertTrue(Math.abs(beforeRef.get().getCenterY() - afterRef.get().getCenterY()) < 0.5);
    }

    @Test
    void propertiesPanelHasNoSaveButtonAndAutosavesEdits() throws Exception {
        Fixture fixture = fixture("autosave-ui.db");
        TaskService taskService = fixture.taskService();
        TaskTag tag = new TaskTag("Дом", "#D49A63");
        Task task = taskService.createTask("Исходное имя", "", tag, 4, null);
        AtomicInteger changes = new AtomicInteger();
        AtomicReference<TaskPropertiesPanel> panelRef = new AtomicReference<>();

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            TaskPropertiesPanel properties = new TaskPropertiesPanel(
                    taskService,
                    changes::incrementAndGet,
                    () -> {
                    },
                    message -> {
                    },
                    parentId -> {
                    },
                    taskId -> {
                    },
                    () -> {
                    }
            );
            panelRef.set(properties);
            properties.setVisible(true);
            properties.setSize(336, 900);
            properties.setTask(taskService.findById(task.getId()).orElseThrow());
            paint(properties);

            assertTrue(findComponents(properties, JButton.class).stream()
                    .noneMatch(button -> button.getText() != null
                            && button.getText().contains("СОХРАНИТЬ")));
            JTextField nameField = findComponents(properties, JTextField.class).stream()
                    .filter(field -> "Исходное имя".equals(field.getText()))
                    .findFirst()
                    .orElseThrow();
            nameField.setText("Новое имя");
            assertEquals(0, changes.get());
        });

        Thread.sleep(800);
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("Новое имя",
                    taskService.findById(task.getId()).orElseThrow().getName());
            TaskPropertiesPanel properties = panelRef.get();
            JComboBox<?> statusCombo = findComponents(properties, JComboBox.class).stream()
                    .findFirst()
                    .orElseThrow();
            statusCombo.setSelectedItem(TaskStatus.IN_PROGRESS);
            assertEquals(TaskStatus.IN_PROGRESS,
                    taskService.findById(task.getId()).orElseThrow().getStatus());
            assertTrue(changes.get() >= 1);
        });
    }

    private static <T extends Component> List<T> findComponents(Container root, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component component : root.getComponents()) {
            if (type.isInstance(component)) {
                result.add(type.cast(component));
            }
            if (component instanceof Container container) {
                result.addAll(findComponents(container, type));
            }
        }
        return result;
    }

    @Test
    void sidebarFallsBackToMainTreeAfterSelectedTreeIsDeleted() throws Exception {
        Fixture fixture = fixture("sidebar-trees.db");
        TaskService taskService = fixture.taskService();
        GraphService graphService = fixture.graphService();
        TaskTree main = taskService.ensureMainTree();
        TaskTree extra = taskService.createTree("Временное");

        SwingUtilities.invokeAndWait(() -> {
            OmarchyTheme.install();
            TaskSidebar sidebar = new TaskSidebar(
                    taskService,
                    graphService,
                    id -> {
                    },
                    new TaskSidebar.TreeActions() {
                        @Override
                        public void selectTree(long treeId) {
                        }

                        @Override
                        public void createTree() {
                        }

                        @Override
                        public void deleteTree(long treeId) {
                        }

                        @Override
                        public void mergeIntoMain(long treeId) {
                        }
                    }
            );
            sidebar.setSize(280, 700);
            sidebar.setSelectedTree(extra.id());
            sidebar.refresh();
            assertEquals(extra.id(), sidebar.getSelectedTreeId());
            paint(sidebar);

            taskService.deleteTree(extra.id());
            sidebar.refresh();
            assertEquals(main.id(), sidebar.getSelectedTreeId());
            paint(sidebar);
        });
    }

    private static void click(JComponent component, double x, double y) {
        dispatch(component, MouseEvent.MOUSE_PRESSED, (int) Math.round(x), (int) Math.round(y), 1);
        dispatch(component, MouseEvent.MOUSE_RELEASED, (int) Math.round(x), (int) Math.round(y), 1);
    }

    private static void dispatch(JComponent component, int id, int x, int y, int clickCount) {
        dispatch(component, id, x, y, clickCount, 0);
    }

    private static void dispatch(
            JComponent component,
            int id,
            int x,
            int y,
            int clickCount,
            int modifiers
    ) {
        component.dispatchEvent(new MouseEvent(
                component,
                id,
                System.currentTimeMillis(),
                modifiers,
                x,
                y,
                clickCount,
                false,
                MouseEvent.BUTTON1
        ));
    }

    private static void paint(JComponent component) {
        int width = Math.max(1, component.getWidth());
        int height = Math.max(1, component.getHeight());
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            component.paint(graphics);
        } finally {
            graphics.dispose();
        }
    }
}
