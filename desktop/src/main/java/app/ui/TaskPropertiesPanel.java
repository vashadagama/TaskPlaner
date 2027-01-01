package app.ui;

import app.exception.DataAccessException;
import app.exception.ValidationException;
import app.model.DependencyKind;
import app.model.Task;
import app.model.TaskDependency;
import app.model.TaskEntry;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.service.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.SpinnerNumberModel;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

public class TaskPropertiesPanel extends JPanel {

    private static final Logger log = LoggerFactory.getLogger(TaskPropertiesPanel.class);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter META_DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    private static final DateTimeFormatter META_SHORT = DateTimeFormatter.ofPattern("dd.MM HH:mm");

    private final TaskService taskService;
    private final Runnable onChanged;
    private final Runnable onDeleteRequested;
    private final Consumer<String> onStatus;
    private final LongConsumer onAddSubtask;
    private final LongConsumer onSelectTask;
    private final Runnable onCloseRequested;

    private final JLabel emptyLabel;
    private final JPanel formPanel;
    private final JScrollPane formScroll;
    private final JPanel subtasksBox;
    private final JPanel dependenciesBox;
    private final JTextField nameField;
    private final JTextArea descriptionArea;
    private final JComboBox<TaskStatus> statusCombo;
    private final JButton quickCompleteButton;
    private final JSpinner prioritySpinner;
    private final JTextField targetField;
    private final JTextField tagNameField;
    private final ColorPalettePicker colorPicker;
    private final JLabel parentLabel;
    private final JLabel metaLabel;
    private final JLabel errorLabel;
    private final Timer autoSaveTimer;
    private boolean updating;
    private boolean dirty;
    private boolean refreshPending;
    private Task currentTask;

    public TaskPropertiesPanel(
            TaskService taskService,
            Runnable onChanged,
            Runnable onDeleteRequested,
            Consumer<String> onStatus
    ) {
        this(taskService, onChanged, onDeleteRequested, onStatus, null, null, null);
    }

    public TaskPropertiesPanel(
            TaskService taskService,
            Runnable onChanged,
            Runnable onDeleteRequested,
            Consumer<String> onStatus,
            LongConsumer onAddSubtask,
            LongConsumer onSelectTask,
            Runnable onCloseRequested
    ) {
        this.taskService = taskService;
        this.onChanged = onChanged;
        this.onDeleteRequested = onDeleteRequested;
        this.onStatus = onStatus;
        this.onAddSubtask = onAddSubtask;
        this.onSelectTask = onSelectTask;
        this.onCloseRequested = onCloseRequested;

        setLayout(new BorderLayout());
        setPreferredSize(new Dimension(320, 0));
        setBackground(OmarchyTheme.SURFACE);
        setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createMatteBorder(0, 1, 0, 0, OmarchyTheme.BORDER),
                new EmptyBorder(14, 13, 13, 13)
        ));

        autoSaveTimer = new Timer(500, e -> persistCurrentTask(false));
        autoSaveTimer.setRepeats(false);

        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        header.setBorder(new EmptyBorder(0, 0, 9, 0));
        JLabel title = new JLabel("СВОЙСТВА");
        title.setFont(OmarchyTheme.mono(Font.BOLD, 12));
        title.setForeground(OmarchyTheme.ACCENT);
        header.add(title, BorderLayout.WEST);
        if (onCloseRequested != null) {
            JButton closeButton = OmarchyTheme.compactButton("×", OmarchyTheme.ButtonKind.SECONDARY);
            closeButton.setToolTipText("Скрыть панель свойств");
            closeButton.addActionListener(e -> onCloseRequested.run());
            header.add(closeButton, BorderLayout.EAST);
        }
        add(header, BorderLayout.NORTH);

        emptyLabel = new JLabel("<html><div style='width:250px'>"
                + "Выберите задачу на холсте или в очереди."
                + "</div></html>");
        emptyLabel.setFont(OmarchyTheme.sans(Font.PLAIN, 12));
        emptyLabel.setForeground(OmarchyTheme.TEXT_FAINT);
        emptyLabel.setBorder(new EmptyBorder(10, 2, 10, 2));
        emptyLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        formPanel = new JPanel();
        formPanel.setOpaque(false);
        formPanel.setLayout(new BoxLayout(formPanel, BoxLayout.Y_AXIS));
        formPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

        nameField = OmarchyTheme.textField(20);
        descriptionArea = new JTextArea(4, 20);
        OmarchyTheme.styleTextArea(descriptionArea);
        JScrollPane descriptionScroll = new JScrollPane(descriptionArea);
        descriptionScroll.setBorder(new LineBorder(OmarchyTheme.BORDER, 1, true));
        descriptionScroll.getViewport().setBackground(OmarchyTheme.SURFACE_2);
        descriptionScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        descriptionScroll.setPreferredSize(new Dimension(270, 78));
        descriptionScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 82));
        descriptionScroll.setAlignmentX(Component.LEFT_ALIGNMENT);

        statusCombo = new JComboBox<>(new DefaultComboBoxModel<>(TaskStatus.values()));
        OmarchyTheme.styleCombo(statusCombo);

        quickCompleteButton = OmarchyTheme.button("✓ ОТМЕТИТЬ ВЫПОЛНЕННОЙ", OmarchyTheme.ButtonKind.SECONDARY);
        quickCompleteButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        quickCompleteButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        quickCompleteButton.addActionListener(e -> toggleCompletion());

        prioritySpinner = new JSpinner(new SpinnerNumberModel(0, 0, 10, 1));
        OmarchyTheme.styleSpinner(prioritySpinner);

        targetField = OmarchyTheme.textField(20);
        targetField.setToolTipText("Формат: yyyy-MM-dd HH:mm. Пустое поле — без срока.");

        tagNameField = OmarchyTheme.textField(20);
        colorPicker = new ColorPalettePicker();

        addField(formPanel, "НАЗВАНИЕ", nameField);
        addField(formPanel, "ОПИСАНИЕ", descriptionScroll);
        addField(formPanel, "СТАТУС", statusCombo);
        formPanel.add(quickCompleteButton);
        formPanel.add(Box.createVerticalStrut(9));
        addField(formPanel, "ПРИОРИТЕТ (0–10)", prioritySpinner);
        addField(formPanel, "СРОК (yyyy-MM-dd HH:mm)", targetField);
        addField(formPanel, "ТЕГ", tagNameField);
        addField(formPanel, "ЦВЕТ ТЕГА (палитра или #RRGGBB)", colorPicker);

        parentLabel = new JLabel(" ");
        parentLabel.setFont(OmarchyTheme.mono(Font.PLAIN, 10));
        parentLabel.setForeground(OmarchyTheme.TEXT_DIM);
        parentLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        parentLabel.setBorder(new EmptyBorder(0, 1, 9, 0));
        parentLabel.setVisible(false);
        formPanel.add(parentLabel);

        JPanel subtasksHeader = new JPanel(new BorderLayout(6, 0));
        subtasksHeader.setOpaque(false);
        subtasksHeader.setAlignmentX(Component.LEFT_ALIGNMENT);
        subtasksHeader.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
        JLabel subtasksLabel = new JLabel("ПОДЗАДАЧИ");
        subtasksLabel.setFont(OmarchyTheme.mono(Font.BOLD, 9));
        subtasksLabel.setForeground(OmarchyTheme.TEXT_FAINT);
        subtasksLabel.setBorder(new EmptyBorder(0, 1, 0, 0));
        subtasksHeader.add(subtasksLabel, BorderLayout.WEST);
        if (onAddSubtask != null) {
            JButton addSubtaskButton = OmarchyTheme.compactButton("+ ДОБАВИТЬ", OmarchyTheme.ButtonKind.SECONDARY);
            addSubtaskButton.setToolTipText("Разбить задачу на подзадачу");
            addSubtaskButton.addActionListener(e -> {
                if (currentTask != null) {
                    onAddSubtask.accept(currentTask.getId());
                }
            });
            subtasksHeader.add(addSubtaskButton, BorderLayout.EAST);
        }
        formPanel.add(subtasksHeader);

        subtasksBox = new JPanel();
        subtasksBox.setOpaque(false);
        subtasksBox.setLayout(new BoxLayout(subtasksBox, BoxLayout.Y_AXIS));
        subtasksBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        formPanel.add(subtasksBox);
        formPanel.add(Box.createVerticalStrut(10));

        JLabel dependenciesLabel = new JLabel("ЗАВИСИМОСТИ");
        dependenciesLabel.setFont(OmarchyTheme.mono(Font.BOLD, 9));
        dependenciesLabel.setForeground(OmarchyTheme.TEXT_FAINT);
        dependenciesLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        dependenciesLabel.setBorder(new EmptyBorder(0, 1, 5, 0));
        formPanel.add(dependenciesLabel);

        dependenciesBox = new JPanel();
        dependenciesBox.setOpaque(false);
        dependenciesBox.setLayout(new BoxLayout(dependenciesBox, BoxLayout.Y_AXIS));
        dependenciesBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        formPanel.add(dependenciesBox);
        formPanel.add(Box.createVerticalStrut(10));

        metaLabel = new JLabel(" ");
        metaLabel.setFont(OmarchyTheme.mono(Font.PLAIN, 9));
        metaLabel.setForeground(OmarchyTheme.TEXT_FAINT);
        metaLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        metaLabel.setBorder(new EmptyBorder(2, 1, 9, 0));
        formPanel.add(metaLabel);

        errorLabel = new JLabel();
        errorLabel.setFont(OmarchyTheme.sans(Font.PLAIN, 11));
        errorLabel.setForeground(OmarchyTheme.RED);
        errorLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        errorLabel.setBorder(new EmptyBorder(0, 1, 9, 0));
        errorLabel.setVisible(false);
        formPanel.add(errorLabel);

        JPanel buttonRow = new JPanel(new GridLayout(1, 1, 8, 0));
        buttonRow.setOpaque(false);
        buttonRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        buttonRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        JButton deleteButton = OmarchyTheme.button("УДАЛИТЬ", OmarchyTheme.ButtonKind.DANGER);
        deleteButton.addActionListener(e -> onDeleteRequested.run());
        buttonRow.add(deleteButton);
        formPanel.add(buttonRow);
        formPanel.setVisible(false);

        installAutoSaveListeners();

        formScroll = new JScrollPane(formPanel);
        formScroll.setBorder(javax.swing.BorderFactory.createEmptyBorder());
        formScroll.setOpaque(false);
        formScroll.getViewport().setOpaque(false);
        formScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        formScroll.getVerticalScrollBar().setUnitIncrement(16);
        formScroll.getVerticalScrollBar().setPreferredSize(new Dimension(8, 0));
        formScroll.setVisible(false);

        JPanel body = new JPanel(new BorderLayout());
        body.setOpaque(false);
        body.add(emptyLabel, BorderLayout.NORTH);
        body.add(formScroll, BorderLayout.CENTER);
        add(body, BorderLayout.CENTER);
    }

    private void addField(JPanel parent, String labelText, JComponent field) {
        JLabel label = new JLabel(labelText);
        label.setFont(OmarchyTheme.mono(Font.BOLD, 9));
        label.setForeground(OmarchyTheme.TEXT_FAINT);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setBorder(new EmptyBorder(0, 1, 4, 0));
        parent.add(label);

        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (field instanceof JTextField textField) {
            textField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        } else if (field instanceof JComboBox<?> comboBox) {
            comboBox.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        } else if (field instanceof JSpinner spinner) {
            spinner.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        } else if (field instanceof ColorPalettePicker picker) {
            picker.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        } else if (field instanceof JScrollPane scrollPane) {
            scrollPane.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        parent.add(field);
        parent.add(Box.createVerticalStrut(8));
    }

    public void setTask(Task task) {
        autoSaveTimer.stop();
        updating = true;
        try {
            applyTask(task);
        } finally {
            updating = false;
        }
    }

    private void applyTask(Task task) {
        this.currentTask = task;
        dirty = false;
        refreshPending = false;
        clearError();
        if (task == null) {
            emptyLabel.setVisible(true);
            formPanel.setVisible(false);
            formScroll.setVisible(false);
            revalidate();
            repaint();
            return;
        }
        nameField.setText(task.getName());
        descriptionArea.setText(task.getDescription() == null ? "" : task.getDescription());
        statusCombo.setSelectedItem(task.getStatus());
        updateQuickComplete(task);
        prioritySpinner.setValue(task.getPriority());
        targetField.setText(task.getTargetTime() == null ? "" : task.getTargetTime().format(DATE_TIME));
        tagNameField.setText(task.getTag() == null || task.getTag().getName() == null ? "" : task.getTag().getName());
        colorPicker.setColorHex(task.getTag() == null || task.getTag().getColorHex() == null
                ? "" : task.getTag().getColorHex());

        if (task.getParentId() != null) {
            String parentName = taskService.findById(task.getParentId()).map(Task::getName)
                    .orElse("ID " + task.getParentId());
            parentLabel.setText("РОДИТЕЛЬ · " + parentName);
            parentLabel.setToolTipText(parentName);
            parentLabel.setVisible(true);
        } else {
            parentLabel.setText(" ");
            parentLabel.setVisible(false);
        }

        String created = task.getCreatedAt() == null ? "—" : task.getCreatedAt().format(META_DATE_TIME);
        String updated = task.getUpdatedAt() == null ? "—" : task.getUpdatedAt().format(META_SHORT);
        metaLabel.setText("ID " + task.getId() + "  ·  создано " + created + "  ·  изм. " + updated);
        updateSubtasks(task);
        updateDependencies(task);

        emptyLabel.setVisible(false);
        formPanel.setVisible(true);
        formScroll.setVisible(true);
        formScroll.getVerticalScrollBar().setValue(0);
        revalidate();
        repaint();
    }

    private void updateQuickComplete(Task task) {
        if (!taskService.findChildren(task.getId()).isEmpty()) {
            quickCompleteButton.setText("ЖДЁТ ЗЕЛЁНОЙ СТРЕЛКИ ВЫХОДА");
            quickCompleteButton.setEnabled(false);
            quickCompleteButton.setToolTipText(
                    "Родительская задача завершается автоматически, когда зелёной становится стрелка выхода из подгруппы");
            return;
        }
        quickCompleteButton.setEnabled(true);
        if (task.getStatus() == TaskStatus.DONE) {
            quickCompleteButton.setText("↩ ВЕРНУТЬ В РАБОТУ");
            quickCompleteButton.setToolTipText("Вернуть выполненную задачу в работу (TODO)");
        } else {
            quickCompleteButton.setText("✓ ОТМЕТИТЬ ВЫПОЛНЕННОЙ");
            quickCompleteButton.setToolTipText(
                    "Отметить задачу выполненной; недоступно, пока не выполнены предшественники");
        }
    }

    private void toggleCompletion() {
        if (currentTask == null) {
            return;
        }
        long taskId = currentTask.getId();
        TaskStatus target = currentTask.getStatus() == TaskStatus.DONE
                ? TaskStatus.TODO
                : TaskStatus.DONE;
        try {
            Task updated = taskService.changeStatus(taskId, target);
            clearError();
            onStatus.accept(target == TaskStatus.DONE
                    ? "Задача выполнена: " + updated.getName()
                    : "Задача возвращена в работу: " + updated.getName());
            onChanged.run();
        } catch (ValidationException e) {
            reloadFromDatabase(taskId);
            showError("Нельзя изменить статус", e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось изменить статус задачи {}", taskId, e);
            reloadFromDatabase(taskId);
            showError("Ошибка сохранения", "Не удалось изменить статус задачи: " + e.getMessage());
        }
    }

    private void updateSubtasks(Task task) {
        subtasksBox.removeAll();
        List<Task> children = taskService.findChildren(task.getId());
        if (children.isEmpty()) {
            JLabel none = new JLabel("Нет подзадач");
            none.setFont(OmarchyTheme.sans(Font.PLAIN, 10));
            none.setForeground(OmarchyTheme.TEXT_FAINT);
            none.setAlignmentX(Component.LEFT_ALIGNMENT);
            none.setBorder(new EmptyBorder(2, 1, 2, 1));
            subtasksBox.add(none);
            return;
        }
        for (Task child : children) {
            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));

            Color statusColor = OmarchyTheme.statusColor(child.getStatus());
            String colorHex = String.format("#%06X", statusColor.getRGB() & 0xFFFFFF);
            JLabel label = new JLabel("<html><span style='color:" + colorHex + "'>●</span> "
                    + escapeHtml(child.getName()) + "</html>");
            label.setFont(OmarchyTheme.sans(Font.PLAIN, 11));
            label.setForeground(OmarchyTheme.TEXT_DIM);
            label.setToolTipText(child.getStatus().name());
            row.add(label, BorderLayout.CENTER);

            if (onSelectTask != null) {
                JButton openButton = OmarchyTheme.compactButton("→", OmarchyTheme.ButtonKind.SECONDARY);
                openButton.setToolTipText("Открыть подзадачу");
                openButton.addActionListener(e -> onSelectTask.accept(child.getId()));
                row.add(openButton, BorderLayout.EAST);
            }
            subtasksBox.add(row);
            subtasksBox.add(Box.createVerticalStrut(3));
        }
    }

    private void updateDependencies(Task task) {
        dependenciesBox.removeAll();
        long taskId = task.getId();
        List<TaskDependency> related = taskService.findAllDependencies().stream()
                .filter(dependency -> dependency.fromId() == taskId || dependency.toId() == taskId)
                .toList();
        List<TaskEntry> entryLinks = taskService.findAllEntries().stream()
                .filter(entry -> entry.parentId() == taskId || entry.taskId() == taskId)
                .toList();
        if (related.isEmpty() && entryLinks.isEmpty()) {
            JLabel none = new JLabel("Нет зависимостей");
            none.setFont(OmarchyTheme.sans(Font.PLAIN, 10));
            none.setForeground(OmarchyTheme.TEXT_FAINT);
            none.setAlignmentX(Component.LEFT_ALIGNMENT);
            none.setBorder(new EmptyBorder(2, 1, 2, 1));
            dependenciesBox.add(none);
            return;
        }
        Map<Long, String> namesById = new HashMap<>();
        for (Task candidate : taskService.findAll()) {
            namesById.put(candidate.getId(), candidate.getName());
        }
        for (TaskDependency dependency : related) {
            boolean incoming = dependency.toId() == taskId;
            long otherId = incoming ? dependency.fromId() : dependency.toId();
            String otherName = namesById.getOrDefault(otherId, "ID " + otherId);
            String text = (incoming
                    ? "← " + otherName + "  (предшественник)"
                    : "→ " + otherName + "  (зависимая)") + dependencyKindMark(dependency.kind());

            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));

            JLabel label = new JLabel(text);
            label.setFont(OmarchyTheme.sans(Font.PLAIN, 11));
            label.setForeground(dependency.optional() ? OmarchyTheme.TEXT_FAINT : OmarchyTheme.TEXT_DIM);
            label.setToolTipText(dependency.fromId() + " → " + dependency.toId()
                    + " " + dependencyKindDescription(dependency.kind()));

            JButton kindButton = OmarchyTheme.compactButton(
                    dependencyKindSymbol(dependency.kind()),
                    OmarchyTheme.ButtonKind.SECONDARY
            );
            DependencyKind nextKind = nextDependencyKind(dependency.kind());
            kindButton.setToolTipText(dependencyKindDescription(dependency.kind())
                    + ". Нажмите, чтобы переключить на: " + dependencyKindName(nextKind) + ".");
            kindButton.addActionListener(e ->
                    changeDependencyKind(dependency.fromId(), dependency.toId(), nextKind));

            JButton removeButton = OmarchyTheme.compactButton("×", OmarchyTheme.ButtonKind.DANGER);
            removeButton.setToolTipText("Удалить зависимость");
            removeButton.addActionListener(e -> removeDependency(dependency.fromId(), dependency.toId()));

            JPanel actions = new JPanel(new GridLayout(1, 2, 4, 0));
            actions.setOpaque(false);
            actions.add(kindButton);
            actions.add(removeButton);

            row.add(label, BorderLayout.CENTER);
            row.add(actions, BorderLayout.EAST);
            dependenciesBox.add(row);
            dependenciesBox.add(Box.createVerticalStrut(3));
        }

        for (TaskEntry entry : entryLinks) {
            boolean incoming = entry.taskId() == taskId;
            long otherId = incoming ? entry.parentId() : entry.taskId();
            String otherName = namesById.getOrDefault(otherId, "ID " + otherId);
            String text = incoming
                    ? "↙ " + otherName + "  · вход от родителя"
                    : "↘ " + otherName + "  · входная линия";

            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));

            JLabel label = new JLabel(text);
            label.setFont(OmarchyTheme.sans(Font.PLAIN, 11));
            label.setForeground(OmarchyTheme.ACCENT);
            label.setToolTipText("Входная линия от линии под названием родителя к подзадаче");

            JButton removeButton = OmarchyTheme.compactButton("×", OmarchyTheme.ButtonKind.DANGER);
            removeButton.setToolTipText("Удалить входную линию");
            removeButton.addActionListener(e -> removeEntry(entry.parentId(), entry.taskId()));

            row.add(label, BorderLayout.CENTER);
            row.add(removeButton, BorderLayout.EAST);
            dependenciesBox.add(row);
            dependenciesBox.add(Box.createVerticalStrut(3));
        }
    }

    private static String dependencyKindSymbol(DependencyKind kind) {
        return switch (kind) {
            case ALTERNATIVE -> "◐";
            case OPTIONAL -> "○";
            case REQUIRED -> "●";
        };
    }

    private static String dependencyKindMark(DependencyKind kind) {
        return switch (kind) {
            case ALTERNATIVE -> "  · ИЛИ";
            case OPTIONAL -> "  · пунктир";
            case REQUIRED -> "";
        };
    }

    private static String dependencyKindName(DependencyKind kind) {
        return switch (kind) {
            case ALTERNATIVE -> "Альтернативная (ИЛИ)";
            case OPTIONAL -> "Необязательная";
            case REQUIRED -> "Обязательная (И)";
        };
    }

    private static String dependencyKindDescription(DependencyKind kind) {
        return switch (kind) {
            case ALTERNATIVE ->
                    "(альтернативная ИЛИ, штрихпунктир: достаточно хотя бы одного из альтернативных предшественников)";
            case OPTIONAL -> "(необязательная, пунктир: не блокирует задачу)";
            case REQUIRED -> "(обязательная И, сплошная: блокирует задачу до выполнения)";
        };
    }

    private static DependencyKind nextDependencyKind(DependencyKind kind) {
        return switch (kind) {
            case REQUIRED -> DependencyKind.ALTERNATIVE;
            case ALTERNATIVE -> DependencyKind.OPTIONAL;
            case OPTIONAL -> DependencyKind.REQUIRED;
        };
    }

    private void changeDependencyKind(long fromId, long toId, DependencyKind kind) {
        try {
            taskService.setDependencyKind(fromId, toId, kind);
            String message = switch (kind) {
                case ALTERNATIVE -> "Зависимость стала альтернативной (ИЛИ, штрихпунктир): ";
                case OPTIONAL -> "Зависимость стала необязательной (пунктир): ";
                case REQUIRED -> "Зависимость стала обязательной (И, сплошная): ";
            };
            onStatus.accept(message + fromId + " → " + toId);
            onChanged.run();
        } catch (ValidationException e) {
            showError("Нельзя изменить тип зависимости", e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось изменить тип зависимости {} -> {}", fromId, toId, e);
            showError("Ошибка сохранения", "Не удалось изменить тип зависимости: " + e.getMessage());
        }
    }

    private void removeEntry(long parentId, long taskId) {
        try {
            taskService.removeEntry(parentId, taskId);
            onStatus.accept("Входная линия удалена: " + parentId + " → " + taskId);
            onChanged.run();
        } catch (ValidationException e) {
            showError("Нельзя удалить входную линию", e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось удалить входную линию {} -> {}", parentId, taskId, e);
            showError("Ошибка сохранения", "Не удалось удалить входную линию: " + e.getMessage());
        }
    }

    private void removeDependency(long fromId, long toId) {
        try {
            taskService.removeDependency(fromId, toId);
            onStatus.accept("Зависимость удалена: " + fromId + " → " + toId);
            onChanged.run();
        } catch (ValidationException e) {
            showError("Нельзя удалить зависимость", e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось удалить зависимость {} -> {}", fromId, toId, e);
            showError("Ошибка сохранения", "Не удалось удалить зависимость: " + e.getMessage());
        }
    }

    public void focusName() {
        if (currentTask == null) {
            return;
        }
        nameField.requestFocusInWindow();
        nameField.selectAll();
    }

    private void installAutoSaveListeners() {
        DocumentListener fieldListener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                scheduleAutoSave();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                scheduleAutoSave();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                scheduleAutoSave();
            }
        };
        nameField.getDocument().addDocumentListener(fieldListener);
        descriptionArea.getDocument().addDocumentListener(fieldListener);
        targetField.getDocument().addDocumentListener(fieldListener);
        tagNameField.getDocument().addDocumentListener(fieldListener);
        colorPicker.getColorField().getDocument().addDocumentListener(fieldListener);

        statusCombo.addActionListener(e -> {
            if (!updating) {
                persistCurrentTask(true);
            }
        });
        prioritySpinner.addChangeListener(e -> {
            if (!updating) {
                scheduleAutoSave();
            }
        });

        FocusAdapter flushOnBlur = new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                flushAutoSave();
            }
        };
        nameField.addFocusListener(flushOnBlur);
        descriptionArea.addFocusListener(flushOnBlur);
        targetField.addFocusListener(flushOnBlur);
        tagNameField.addFocusListener(flushOnBlur);
        colorPicker.getColorField().addFocusListener(flushOnBlur);

        KeyAdapter enterFlush = new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER && !e.isShiftDown()) {
                    flushAutoSave();
                    e.consume();
                }
            }
        };
        nameField.addKeyListener(enterFlush);
        targetField.addKeyListener(enterFlush);
        tagNameField.addKeyListener(enterFlush);
        colorPicker.getColorField().addKeyListener(enterFlush);
    }

    private void scheduleAutoSave() {
        if (updating || currentTask == null) {
            return;
        }
        dirty = true;
        autoSaveTimer.restart();
    }

    private void flushAutoSave() {
        if (updating || currentTask == null) {
            return;
        }
        autoSaveTimer.stop();
        if (dirty) {
            persistCurrentTask(true);
        } else if (refreshPending) {
            refreshPending = false;
            onChanged.run();
        }
    }

    private void persistCurrentTask(boolean notifyChanged) {
        if (currentTask == null || updating) {
            return;
        }
        autoSaveTimer.stop();
        long taskId = currentTask.getId();
        try {
            LocalDateTime targetTime = parseTargetTime(targetField.getText());
            currentTask.setName(nameField.getText().trim());
            currentTask.setDescription(descriptionArea.getText());
            currentTask.setTag(new TaskTag(tagNameField.getText().trim(), colorPicker.getColorHex()));
            currentTask.setPriority((Integer) prioritySpinner.getValue());
            currentTask.setStatus((TaskStatus) statusCombo.getSelectedItem());
            currentTask.setTargetTime(targetTime);
            taskService.updateTask(currentTask);
            dirty = false;
            clearError();
            onStatus.accept("Задача сохранена: " + currentTask.getName());
            if (notifyChanged) {
                refreshPending = false;
                onChanged.run();
            } else {
                refreshPending = true;
            }
        } catch (ValidationException e) {
            if (notifyChanged) {
                reloadFromDatabase(taskId);
            }
            showAutoSaveError(e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось сохранить задачу {}", taskId, e);
            if (notifyChanged) {
                reloadFromDatabase(taskId);
            }
            showAutoSaveError("Не удалось сохранить задачу: " + e.getMessage());
        }
    }

    private void showAutoSaveError(String message) {
        onStatus.accept(message);
        String html = "<html><div style='width:250px'>" + escapeHtml(message) + "</div></html>";
        errorLabel.setText(html);
        errorLabel.setToolTipText(message);
        errorLabel.setVisible(true);
        revalidate();
        repaint();
    }

    private LocalDateTime parseTargetTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw.trim(), DATE_TIME);
        } catch (DateTimeParseException e) {
            throw new ValidationException("Неверный формат срока. Ожидается yyyy-MM-dd HH:mm");
        }
    }

    private void reloadFromDatabase(long taskId) {
        try {
            setTask(taskService.findById(taskId).orElse(null));
        } catch (DataAccessException e) {
            log.error("Не удалось перечитать задачу {} после ошибки сохранения", taskId, e);
        }
    }

    private void clearError() {
        errorLabel.setText("");
        errorLabel.setVisible(false);
    }

    private void showError(String title, String message) {
        onStatus.accept(message);
        String html = "<html><div style='width:250px'>" + escapeHtml(message) + "</div></html>";
        errorLabel.setText(html);
        errorLabel.setToolTipText(message);
        errorLabel.setVisible(true);
        revalidate();
        repaint();
        JOptionPane.showMessageDialog(this, message, title, JOptionPane.WARNING_MESSAGE);
    }

    private static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
