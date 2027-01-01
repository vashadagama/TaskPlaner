package app.ui;

import app.exception.DataAccessException;
import app.exception.ValidationException;
import app.model.Task;
import app.model.TaskTree;
import app.repository.LayoutRepository;
import app.service.GraphService;
import app.service.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.geom.Point2D;
import java.util.Optional;

public class MainFrame extends JFrame {

    private static final Logger log = LoggerFactory.getLogger(MainFrame.class);

    private final TaskService taskService;
    private final GraphService graphService;
    private final LayoutRepository layoutRepository;
    private final GraphCanvas graphCanvas;
    private final TaskSidebar sidebar;
    private final TaskPropertiesPanel propertiesPanel;
    private final JLabel statusLeft;
    private final JLabel statusRight;
    private JButton addSubtaskButton;
    private Long selectedTaskId;
    private Long selectedTreeId;

    public MainFrame(
            TaskService taskService,
            GraphService graphService,
            LayoutRepository layoutRepository
    ) {
        super("Task Planner");
        this.taskService = taskService;
        this.graphService = graphService;
        this.layoutRepository = layoutRepository;

        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(980, 600));
        setSize(new Dimension(1220, 690));
        setLocationRelativeTo(null);
        getContentPane().setBackground(OmarchyTheme.BG);
        setLayout(new BorderLayout());

        graphCanvas = new GraphCanvas(
                taskService,
                graphService,
                layoutRepository,
                () -> refreshAll(selectedTaskId),
                taskId -> selectTask(taskId, false),
                new GraphCanvas.NodeCreateHandler() {
                    @Override
                    public void create(Long parentId, double x, double y) {
                        createNodeAt(parentId, x, y, null);
                    }

                    @Override
                    public void createRoot(long treeId, double x, double y) {
                        createNodeAt(null, x, y, treeId);
                    }
                },
                this::editTask,
                this::setStatus
        );
        sidebar = new TaskSidebar(
                taskService,
                graphService,
                taskId -> selectTask(taskId, true),
                new TaskSidebar.TreeActions() {
                    @Override
                    public void selectTree(long treeId) {
                        focusTree(treeId);
                    }

                    @Override
                    public void createTree() {
                        createTree();
                    }

                    @Override
                    public void deleteTree(long treeId) {
                        deleteTree(treeId);
                    }

                    @Override
                    public void mergeIntoMain(long treeId) {
                        mergeTreeIntoMain(treeId);
                    }
                }
        );
        propertiesPanel = new TaskPropertiesPanel(
                taskService,
                () -> refreshAll(selectedTaskId),
                () -> {
                    if (selectedTaskId != null) {
                        deleteTask(selectedTaskId);
                    }
                },
                this::setStatus,
                parentId -> {
                    Point2D.Double position = graphCanvas.newSubtaskPosition(parentId);
                    createNodeAt(parentId, position.x, position.y, null);
                },
                taskId -> selectTask(taskId, true),
                this::clearSelection
        );
        propertiesPanel.setVisible(false);

        statusLeft = new JLabel("Готово");
        statusRight = new JLabel("ВСЕГО 0  ·  READY 0  ·  BLOCKED 0");

        add(buildHeader(), BorderLayout.NORTH);
        add(sidebar, BorderLayout.WEST);
        add(graphCanvas, BorderLayout.CENTER);
        add(propertiesPanel, BorderLayout.EAST);
        add(buildStatusBar(), BorderLayout.SOUTH);

        refreshAll(null);
    }

    private JPanel buildHeader() {
        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setBackground(OmarchyTheme.SURFACE);
        header.setBorder(new CompoundBorder(
                new MatteBorder(0, 0, 1, 0, OmarchyTheme.BORDER),
                new EmptyBorder(7, 14, 7, 14)
        ));

        JPanel brand = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        brand.setOpaque(false);

        JLabel title = new JLabel("Task Planner");
        title.setFont(OmarchyTheme.sans(Font.BOLD, 15));
        title.setForeground(OmarchyTheme.TEXT);
        brand.add(title);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        actions.setOpaque(false);

        JButton newTaskButton = OmarchyTheme.compactButton("+ Задача", OmarchyTheme.ButtonKind.PRIMARY);
        newTaskButton.setToolTipText("Создать задачу внутри самой глубокой открытой подгруппы или на верхнем уровне");
        newTaskButton.addActionListener(e -> createTaskAtCenter());

        addSubtaskButton = OmarchyTheme.compactButton("+ Подзадача", OmarchyTheme.ButtonKind.SECONDARY);
        addSubtaskButton.setToolTipText("Добавить подзадачу к выбранной задаче (до 10 уровней вложенности)");
        addSubtaskButton.setEnabled(false);
        addSubtaskButton.addActionListener(e -> createSubtaskForSelected());

        JButton deleteButton = OmarchyTheme.compactButton("Удалить", OmarchyTheme.ButtonKind.DANGER);
        deleteButton.setToolTipText("Удалить выбранную задачу вместе с подзадачами, связями и позициями");
        deleteButton.addActionListener(e -> {
            if (selectedTaskId != null) {
                deleteTask(selectedTaskId);
            } else {
                setStatus("Сначала выберите задачу");
            }
        });

        JButton autoLayoutButton = OmarchyTheme.compactButton("Разложить", OmarchyTheme.ButtonKind.SECONDARY);
        autoLayoutButton.setToolTipText("Разложить задачи по слоям независимо в каждой группе подзадач и сбросить ручные позиции");
        autoLayoutButton.addActionListener(e -> {
            graphCanvas.autoLayout();
            refreshAll(selectedTaskId);
        });

        JButton refreshButton = OmarchyTheme.compactButton("Обновить", OmarchyTheme.ButtonKind.SECONDARY);
        refreshButton.setToolTipText("Перечитать задачи, зависимости, деревья и позиции из базы");
        refreshButton.addActionListener(e -> {
            refreshAll(selectedTaskId);
            setStatus("Данные обновлены");
        });

        JButton zoomOutButton = OmarchyTheme.compactButton("−", OmarchyTheme.ButtonKind.SECONDARY);
        zoomOutButton.setToolTipText("Уменьшить масштаб");
        zoomOutButton.addActionListener(e -> graphCanvas.zoomOut());

        JButton zoomResetButton = OmarchyTheme.compactButton("Сброс", OmarchyTheme.ButtonKind.SECONDARY);
        zoomResetButton.setToolTipText("Вернуться к основному дереву «НАЧАЛО» и вписать его в экран");
        zoomResetButton.addActionListener(e -> graphCanvas.resetView());

        JButton zoomInButton = OmarchyTheme.compactButton("+", OmarchyTheme.ButtonKind.SECONDARY);
        zoomInButton.setToolTipText("Приблизить — раскрывает подзадачи следующего уровня");
        zoomInButton.addActionListener(e -> graphCanvas.zoomIn());

        actions.add(newTaskButton);
        actions.add(addSubtaskButton);
        actions.add(deleteButton);
        actions.add(autoLayoutButton);
        actions.add(refreshButton);
        actions.add(zoomOutButton);
        actions.add(zoomResetButton);
        actions.add(zoomInButton);

        header.add(brand, BorderLayout.WEST);
        header.add(actions, BorderLayout.EAST);
        return header;
    }

    private JPanel buildStatusBar() {
        JPanel bar = new JPanel(new BorderLayout(12, 0));
        bar.setBackground(OmarchyTheme.SURFACE);
        bar.setBorder(new CompoundBorder(
                new MatteBorder(1, 0, 0, 0, OmarchyTheme.BORDER),
                new EmptyBorder(4, 14, 4, 14)
        ));

        statusLeft.setFont(OmarchyTheme.mono(Font.PLAIN, 9));
        statusLeft.setForeground(OmarchyTheme.TEXT_DIM);
        statusLeft.setToolTipText(
                "Колесо мыши — масштаб и раскрытие подзадач · "
                        + "карточка — перемещение с плавным притяжением к сетке · "
                        + "нижняя полоса карточки — потянуть связь к другой задаче · "
                        + "линия под названием раскрытой задачи — потянуть входную линию к подзадаче · "
                        + "наконечник стрелки — сменить цель · "
                        + "пустое место — панорамирование, двойной клик — новая задача · "
                        + "Shift — необязательная связь, Alt/Ctrl — альтернативная ИЛИ"
        );

        statusRight.setFont(OmarchyTheme.mono(Font.PLAIN, 9));
        statusRight.setForeground(OmarchyTheme.TEXT_FAINT);

        bar.add(statusLeft, BorderLayout.WEST);
        bar.add(statusRight, BorderLayout.EAST);
        return bar;
    }

    private void refreshAll(Long preferredSelection) {
        Long keepId = preferredSelection != null ? preferredSelection : selectedTaskId;
        try {
            graphCanvas.reloadData();
            if (taskService.supportsTrees()) {
                sidebar.setSelectedTree(selectedTreeId);
            }
            sidebar.refresh();
            if (taskService.supportsTrees()) {
                Long resolvedTree = sidebar.getSelectedTreeId();
                if (resolvedTree != null) {
                    selectedTreeId = resolvedTree;
                }
            }

            Task selected = keepId == null ? null : taskService.findById(keepId).orElse(null);
            selectedTaskId = selected == null ? null : selected.getId();
            graphCanvas.setSelectedTaskId(selectedTaskId);
            propertiesPanel.setTask(selected);
            propertiesPanel.setVisible(selected != null);
            if (addSubtaskButton != null) {
                addSubtaskButton.setEnabled(selected != null);
            }
            updateStatusCounts();
            revalidate();
            repaint();
        } catch (DataAccessException e) {
            log.error("Не удалось обновить интерфейс", e);
            showError("Ошибка загрузки", "Не удалось загрузить данные: " + e.getMessage());
        }
    }

    private void updateStatusCounts() {
        int total = taskService.findAll().size();
        int ready = graphService.getReadyTasks().size();
        int blocked = graphService.getBlockedTasks().size();
        statusRight.setText("ВСЕГО " + total + "  ·  READY " + ready + "  ·  BLOCKED " + blocked);
    }

    private void selectTask(long taskId, boolean focus) {
        Optional<Task> found;
        try {
            found = taskService.findById(taskId);
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить задачу {}", taskId, e);
            showError("Ошибка загрузки", "Не удалось загрузить задачу: " + e.getMessage());
            return;
        }
        if (found.isEmpty()) {
            clearSelection();
            setStatus("Задача не найдена");
            return;
        }
        selectedTaskId = taskId;
        if (taskService.supportsTrees()) {
            Long taskTreeId = resolveTaskTreeId(found.get());
            if (taskTreeId != null && !taskTreeId.equals(selectedTreeId)) {
                selectedTreeId = taskTreeId;
                sidebar.setSelectedTree(taskTreeId);
            }
        }
        graphCanvas.setSelectedTaskId(taskId);
        propertiesPanel.setTask(found.get());
        propertiesPanel.setVisible(true);
        if (addSubtaskButton != null) {
            addSubtaskButton.setEnabled(true);
        }
        if (focus) {
            graphCanvas.focusTask(taskId);
        }
        revalidate();
        repaint();
        setStatus((focus ? "Фокус на задаче: " : "Выбрана задача: ") + found.get().getName());
    }

    private Long resolveTaskTreeId(Task task) {
        Task current = task;
        java.util.Set<Long> seen = new java.util.HashSet<>();
        while (current != null && seen.add(current.getId())) {
            if (current.getTreeId() != null) {
                return current.getTreeId();
            }
            current = current.getParentId() == null
                    ? null
                    : taskService.findById(current.getParentId()).orElse(null);
        }
        return selectedTreeId;
    }

    private void clearSelection() {
        selectedTaskId = null;
        graphCanvas.setSelectedTaskId(null);
        propertiesPanel.setTask(null);
        propertiesPanel.setVisible(false);
        if (addSubtaskButton != null) {
            addSubtaskButton.setEnabled(false);
        }
        revalidate();
        repaint();
        setStatus("Панель свойств скрыта");
    }

    private void editTask(long taskId) {
        selectTask(taskId, true);
        propertiesPanel.focusName();
    }

    private void createTaskAtCenter() {
        Long parentId = graphCanvas.creationParentId();
        if (parentId != null) {
            Point2D.Double position = graphCanvas.newSubtaskPosition(parentId);
            createNodeAt(parentId, position.x, position.y, null);
            return;
        }
        Point2D.Double position = graphCanvas.newRootTaskPosition(
                selectedTreeId == null ? -1L : selectedTreeId
        );
        createNodeAt(null, position.x, position.y, selectedTreeId);
    }

    private void createSubtaskForSelected() {
        if (selectedTaskId == null) {
            setStatus("Сначала выберите задачу для подзадачи");
            return;
        }
        long parentId = selectedTaskId;
        Point2D.Double position = graphCanvas.newSubtaskPosition(parentId);
        createNodeAt(parentId, position.x, position.y, null);
    }

    private void createNodeAt(Long parentId, double x, double y, Long targetTreeId) {
        Task parent = null;
        if (parentId != null) {
            try {
                parent = taskService.findById(parentId).orElse(null);
            } catch (DataAccessException e) {
                log.error("Не удалось загрузить родительскую задачу {}", parentId, e);
                showError("Ошибка загрузки", "Не удалось загрузить родительскую задачу: " + e.getMessage());
                return;
            }
            if (parent == null) {
                refreshAll(null);
                return;
            }
        }

        TaskTree targetTree = null;
        Long effectiveTreeId = parentId == null ? targetTreeId : null;
        if (effectiveTreeId != null && taskService.supportsTrees()) {
            try {
                targetTree = taskService.findTree(effectiveTreeId).orElse(null);
            } catch (DataAccessException e) {
                log.error("Не удалось загрузить дерево {}", effectiveTreeId, e);
                showError("Ошибка загрузки", "Не удалось загрузить дерево: " + e.getMessage());
                return;
            }
            if (targetTree == null) {
                refreshAll(null);
                setStatus("Дерево не найдено");
                return;
            }
        }

        Task created = TaskCreateDialog.showDialog(
                this,
                taskService,
                parent,
                effectiveTreeId,
                targetTree == null ? null : targetTree.name()
        );
        if (created == null) {
            return;
        }
        try {
            layoutRepository.savePosition(created.getId(), x, y);
        } catch (DataAccessException e) {
            log.error("Не удалось сохранить позицию новой задачи {}", created.getId(), e);
            showError("Ошибка сохранения", "Задача создана, но позиция не сохранена: " + e.getMessage());
        }
        if (parentId != null) {
            graphCanvas.expandTask(parentId);
        }
        if (parentId == null && targetTree != null) {
            selectedTreeId = targetTree.id();
        }
        refreshAll(created.getId());
        graphCanvas.focusTask(created.getId());
        setStatus((parentId == null ? "Создана задача: " : "Создана подзадача: ") + created.getName());
    }

    private void focusTree(long treeId) {
        if (!taskService.supportsTrees()) {
            return;
        }
        try {
            Optional<TaskTree> found = taskService.findTree(treeId);
            if (found.isEmpty()) {
                refreshAll(selectedTaskId);
                return;
            }
            selectedTreeId = treeId;
            sidebar.setSelectedTree(treeId);
            graphCanvas.focusTree(treeId);
            setStatus("Дерево: " + found.get().name());
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить дерево {}", treeId, e);
            showError("Ошибка загрузки", "Не удалось загрузить дерево: " + e.getMessage());
        }
    }

    private void createTree() {
        if (!taskService.supportsTrees()) {
            return;
        }
        String name = JOptionPane.showInputDialog(
                this,
                "Название нового дерева:",
                "Новое дерево",
                JOptionPane.PLAIN_MESSAGE
        );
        if (name == null) {
            return;
        }
        try {
            TaskTree created = taskService.createTree(name);
            selectedTreeId = created.id();
            refreshAll(selectedTaskId);
            sidebar.setSelectedTree(created.id());
            graphCanvas.focusTree(created.id());
            setStatus("Создано дерево: " + created.name());
        } catch (ValidationException e) {
            showError("Нельзя создать дерево", e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось сохранить дерево", e);
            showError("Ошибка сохранения", "Не удалось сохранить дерево: " + e.getMessage());
        }
    }

    private void deleteTree(long treeId) {
        if (!taskService.supportsTrees()) {
            return;
        }
        TaskTree tree;
        int taskCount;
        try {
            Optional<TaskTree> found = taskService.findTree(treeId);
            if (found.isEmpty()) {
                refreshAll(selectedTaskId);
                return;
            }
            tree = found.get();
            if (tree.main()) {
                showError("Нельзя удалить дерево", "Основное дерево «" + tree.name() + "» удалить нельзя");
                return;
            }
            taskCount = taskService.findTreeTasks(treeId).size();
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить дерево {} перед удалением", treeId, e);
            showError("Ошибка загрузки", "Не удалось загрузить дерево: " + e.getMessage());
            return;
        }

        String message = "Удалить дерево \"" + tree.name() + "\"?\n\n"
                + (taskCount > 0
                ? "Вместе с ним будут удалены задачи: " + taskCount + ".\n"
                : "Дерево пустое.\n")
                + "Действие необратимо.";
        int answer = JOptionPane.showConfirmDialog(
                this,
                message,
                "Удаление дерева",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE
        );
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            taskService.deleteTree(treeId);
            selectedTaskId = null;
            try {
                selectedTreeId = taskService.findMainTree().map(TaskTree::id).orElse(null);
            } catch (DataAccessException e) {
                selectedTreeId = null;
            }
            refreshAll(null);
            if (selectedTreeId != null) {
                graphCanvas.focusTree(selectedTreeId);
            }
            setStatus("Дерево удалено: " + tree.name()
                    + (taskCount > 0 ? " (задач: " + taskCount + ")" : ""));
        } catch (ValidationException e) {
            showError("Нельзя удалить дерево", e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось удалить дерево {}", treeId, e);
            showError("Ошибка сохранения", "Не удалось удалить дерево: " + e.getMessage());
        }
    }

    private void mergeTreeIntoMain(long treeId) {
        if (!taskService.supportsTrees()) {
            return;
        }
        TaskTree tree;
        int taskCount;
        try {
            Optional<TaskTree> found = taskService.findTree(treeId);
            if (found.isEmpty()) {
                refreshAll(selectedTaskId);
                return;
            }
            tree = found.get();
            if (tree.main()) {
                showError("Нельзя слить дерево", "Основное дерево «" + tree.name() + "» нельзя слить с другим");
                return;
            }
            taskCount = taskService.findTreeTasks(treeId).size();
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить дерево {} перед слиянием", treeId, e);
            showError("Ошибка загрузки", "Не удалось загрузить дерево: " + e.getMessage());
            return;
        }

        String message = "Слить дерево \"" + tree.name() + "\" с основным деревом «"
                + TaskTree.MAIN_NAME + "\"?\n\n"
                + (taskCount > 0
                ? "Задачи дерева (" + taskCount + ") перейдут в основное дерево.\n"
                : "Дерево пустое.\n")
                + "Отдельный узел «НАЧАЛО» этого дерева исчезнет.";
        int answer = JOptionPane.showConfirmDialog(
                this,
                message,
                "Слияние деревьев",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE
        );
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            taskService.mergeIntoMain(treeId);
            try {
                selectedTreeId = taskService.findMainTree().map(TaskTree::id).orElse(null);
            } catch (DataAccessException e) {
                selectedTreeId = null;
            }
            refreshAll(selectedTaskId);
            if (selectedTreeId != null) {
                graphCanvas.focusTree(selectedTreeId);
            }
            setStatus("Дерево «" + tree.name() + "» слито с «" + TaskTree.MAIN_NAME + "»"
                    + (taskCount > 0 ? " (задач: " + taskCount + ")" : ""));
        } catch (ValidationException e) {
            showError("Нельзя слить дерево", e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось сохранить слияние дерева {}", treeId, e);
            showError("Ошибка сохранения", "Не удалось слить дерево: " + e.getMessage());
        }
    }

    private void deleteTask(long taskId) {
        Optional<Task> found;
        try {
            found = taskService.findById(taskId);
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить задачу {} перед удалением", taskId, e);
            showError("Ошибка загрузки", "Не удалось загрузить задачу: " + e.getMessage());
            return;
        }
        if (found.isEmpty()) {
            refreshAll(null);
            return;
        }
        Task task = found.get();
        int subtaskCount = 0;
        try {
            subtaskCount = Math.max(0, taskService.findSubtreeIds(taskId).size() - 1);
        } catch (ValidationException e) {
            log.warn("Не удалось определить поддерево задачи {}: {}", taskId, e.getMessage());
        }
        String message = "Удалить задачу \"" + task.getName() + "\"?\n\n"
                + (subtaskCount > 0
                ? "Вместе с ней будут удалены подзадачи: " + subtaskCount + ".\n\n"
                : "")
                + "Связи с другими задачами и позиции на холсте также будут удалены.";
        int answer = JOptionPane.showConfirmDialog(
                this,
                message,
                "Удаление задачи",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE
        );
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            taskService.deleteTask(taskId);
            selectedTaskId = null;
            refreshAll(null);
            setStatus("Задача удалена: " + task.getName()
                    + (subtaskCount > 0 ? " (подзадач: " + subtaskCount + ")" : ""));
        } catch (ValidationException e) {
            showError("Нельзя удалить задачу", e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось удалить задачу {}", taskId, e);
            showError("Ошибка сохранения", "Не удалось удалить задачу: " + e.getMessage());
        }
    }

    private void setStatus(String message) {
        if (message != null) {
            statusLeft.setText(message);
        }
    }

    private void showError(String title, String message) {
        setStatus(message);
        JOptionPane.showMessageDialog(this, message, title, JOptionPane.WARNING_MESSAGE);
    }
}
