package app.ui;

import app.exception.DataAccessException;
import app.exception.ValidationException;
import app.model.Task;
import app.model.TaskTag;
import app.service.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Window;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

public final class TaskCreateDialog extends JDialog {

    private static final Logger log = LoggerFactory.getLogger(TaskCreateDialog.class);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final TaskService taskService;
    private final Task parentTask;
    private final Long targetTreeId;
    private final String targetTreeName;
    private final JTextField nameField = OmarchyTheme.textField(20);
    private final JTextArea descriptionArea = new JTextArea(3, 20);
    private final JTextField tagNameField = OmarchyTheme.textField(20);
    private final ColorPalettePicker colorPicker = new ColorPalettePicker();
    private final JSpinner prioritySpinner = new JSpinner(new SpinnerNumberModel(5, 0, 10, 1));
    private final JTextField targetField = OmarchyTheme.textField(20);
    private final JLabel errorLabel = new JLabel();
    private Task createdTask;

    private TaskCreateDialog(
            Window owner,
            TaskService taskService,
            Task parentTask,
            Long targetTreeId,
            String targetTreeName
    ) {
        super(owner, parentTask == null ? "Новая задача" : "Новая подзадача", ModalityType.APPLICATION_MODAL);
        this.taskService = taskService;
        this.parentTask = parentTask;
        this.targetTreeId = targetTreeId;
        this.targetTreeName = targetTreeName;

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);
        getContentPane().setBackground(OmarchyTheme.SURFACE);
        getRootPane().setBorder(new LineBorder(OmarchyTheme.BORDER, 1));

        OmarchyTheme.styleTextArea(descriptionArea);
        JScrollPane descriptionScroll = new JScrollPane(descriptionArea);
        descriptionScroll.setBorder(new LineBorder(OmarchyTheme.BORDER, 1, true));
        descriptionScroll.getViewport().setBackground(OmarchyTheme.SURFACE_2);
        descriptionScroll.setPreferredSize(new Dimension(340, 86));
        descriptionScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 90));
        descriptionScroll.setAlignmentX(Component.LEFT_ALIGNMENT);

        OmarchyTheme.styleSpinner(prioritySpinner);
        tagNameField.setText("Работа");
        colorPicker.setColorHex(OmarchyTheme.toHex(OmarchyTheme.ACCENT));
        targetField.setToolTipText("Формат: yyyy-MM-dd HH:mm. Пустое поле — без срока.");

        JPanel content = new JPanel();
        content.setBackground(OmarchyTheme.SURFACE);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBorder(new EmptyBorder(18, 22, 16, 22));

        JLabel title = new JLabel(parentTask == null ? "НОВАЯ ЗАДАЧА" : "НОВАЯ ПОДЗАДАЧА");
        title.setFont(OmarchyTheme.mono(Font.BOLD, 15));
        title.setForeground(OmarchyTheme.ACCENT);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(title);

        String subtitleText = parentTask != null
                ? "в задаче: " + parentTask.getName()
                : (targetTreeName == null || targetTreeName.isBlank()
                ? "добавить задачу в планировщик"
                : "в дереве: " + targetTreeName);
        JLabel subtitle = new JLabel("<html><div style='width:340px'>" + escapeHtml(subtitleText) + "</div></html>");
        subtitle.setFont(OmarchyTheme.sans(Font.PLAIN, 11));
        subtitle.setForeground(OmarchyTheme.TEXT_FAINT);
        subtitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        subtitle.setBorder(new EmptyBorder(4, 0, 14, 0));
        content.add(subtitle);

        addField(content, "НАЗВАНИЕ", nameField);
        addField(content, "ОПИСАНИЕ", descriptionScroll);
        addField(content, "ТЕГ", tagNameField);
        addField(content, "ЦВЕТ ТЕГА (палитра или #RRGGBB)", colorPicker);
        addField(content, "ПРИОРИТЕТ (0–10)", prioritySpinner);
        addField(content, "СРОК (yyyy-MM-dd HH:mm)", targetField);

        errorLabel.setFont(OmarchyTheme.sans(Font.PLAIN, 11));
        errorLabel.setForeground(OmarchyTheme.RED);
        errorLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        errorLabel.setVisible(false);
        errorLabel.setBorder(new EmptyBorder(0, 1, 8, 0));
        content.add(errorLabel);

        JPanel buttons = new JPanel(new GridLayout(1, 2, 8, 0));
        buttons.setOpaque(false);
        buttons.setAlignmentX(Component.LEFT_ALIGNMENT);
        buttons.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        JButton cancelButton = OmarchyTheme.button("ОТМЕНА", OmarchyTheme.ButtonKind.SECONDARY);
        JButton createButton = OmarchyTheme.button("СОЗДАТЬ", OmarchyTheme.ButtonKind.PRIMARY);
        cancelButton.addActionListener(e -> dispose());
        createButton.addActionListener(e -> createTask());
        buttons.add(cancelButton);
        buttons.add(createButton);
        content.add(buttons);
        getRootPane().setDefaultButton(createButton);

        setLayout(new BorderLayout());
        add(content, BorderLayout.CENTER);
        pack();
        setLocationRelativeTo(owner);
        getRootPane().setPreferredSize(new Dimension(410, getRootPane().getPreferredSize().height));
        pack();
        setLocationRelativeTo(owner);
        nameField.requestFocusInWindow();
    }

    public static Task showDialog(Component parent, TaskService taskService) {
        return showDialog(parent, taskService, null);
    }

    public static Task showDialog(Component parent, TaskService taskService, Task parentTask) {
        return showDialog(parent, taskService, parentTask, null, null);
    }

    public static Task showDialog(
            Component parent,
            TaskService taskService,
            Task parentTask,
            Long targetTreeId,
            String targetTreeName
    ) {
        Window owner = parent == null ? null : javax.swing.SwingUtilities.getWindowAncestor(parent);
        TaskCreateDialog dialog = new TaskCreateDialog(owner, taskService, parentTask, targetTreeId, targetTreeName);
        dialog.setVisible(true);
        return dialog.createdTask;
    }

    private void addField(JPanel parent, String labelText, JComponent field) {
        JLabel label = new JLabel(labelText);
        label.setFont(OmarchyTheme.mono(Font.BOLD, 9));
        label.setForeground(OmarchyTheme.TEXT_FAINT);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setBorder(new EmptyBorder(0, 1, 5, 0));
        parent.add(label);

        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (field instanceof JTextField textField) {
            textField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        } else if (field instanceof ColorPalettePicker picker) {
            picker.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        } else if (field instanceof JSpinner spinner) {
            spinner.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        }
        parent.add(field);
        parent.add(Box.createVerticalStrut(10));
    }

    private void createTask() {
        try {
            LocalDateTime targetTime = parseTargetTime(targetField.getText());
            Task task = taskService.createTask(
                    nameField.getText().trim(),
                    descriptionArea.getText(),
                    new TaskTag(tagNameField.getText().trim(), colorPicker.getColorHex()),
                    (Integer) prioritySpinner.getValue(),
                    targetTime,
                    parentTask == null ? null : parentTask.getId(),
                    parentTask == null ? targetTreeId : null
            );
            createdTask = task;
            dispose();
        } catch (ValidationException e) {
            showError(e.getMessage());
        } catch (DataAccessException e) {
            log.error("Не удалось создать задачу", e);
            showError("Ошибка сохранения: " + e.getMessage());
        }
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

    private void showError(String message) {
        String html = "<html><div style='width:330px'>" + escapeHtml(message) + "</div></html>";
        errorLabel.setText(html);
        errorLabel.setToolTipText(message);
        errorLabel.setVisible(true);
        pack();
        setLocationRelativeTo(getOwner());
    }

    private static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
