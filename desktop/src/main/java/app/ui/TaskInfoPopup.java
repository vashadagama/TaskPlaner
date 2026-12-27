package app.ui;

import app.exception.DataAccessException;
import app.model.Task;
import app.model.TaskTag;
import app.service.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.LongConsumer;

/**
 * Компактная всплывающая карточка «i»: полные сведения о задаче, которые не помещаются
 * на минималистичный узел графа.
 */
public final class TaskInfoPopup {

    private static final Logger log = LoggerFactory.getLogger(TaskInfoPopup.class);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private TaskInfoPopup() {
    }

    public static void show(
            Component invoker,
            int x,
            int y,
            Task task,
            TaskService taskService,
            LongConsumer onEdit
    ) {
        if (invoker == null || task == null) {
            return;
        }
        JPopupMenu popup = new JPopupMenu();
        popup.setBorder(new LineBorder(OmarchyTheme.BORDER, 1));
        popup.setBackground(OmarchyTheme.SURFACE);

        JPanel content = new JPanel();
        content.setOpaque(true);
        content.setBackground(OmarchyTheme.SURFACE);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBorder(new EmptyBorder(14, 16, 14, 16));

        JLabel title = new JLabel("<html><div style='width:258px'><b>" + escapeHtml(task.getName())
                + "</b></div></html>");
        title.setFont(OmarchyTheme.sans(Font.BOLD, 13));
        title.setForeground(OmarchyTheme.TEXT);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(title);
        content.add(Box.createVerticalStrut(5));

        JLabel status = new JLabel("<html><span style='color:" + htmlColor(OmarchyTheme.statusColor(task.getStatus()))
                + "'>●</span> " + escapeHtml(task.getStatus().name())
                + " &nbsp;·&nbsp; приоритет " + task.getPriority() + "</html>");
        status.setFont(OmarchyTheme.mono(Font.BOLD, 10));
        status.setForeground(OmarchyTheme.TEXT_DIM);
        status.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(status);
        content.add(Box.createVerticalStrut(12));

        addRow(content, "СРОК", task.getTargetTime() == null
                ? "без срока"
                : task.getTargetTime().format(DATE_TIME));

        TaskTag tag = task.getTag();
        if (tag == null) {
            addRow(content, "ТЕГ", "без тега");
        } else {
            Color tagColor = OmarchyTheme.parseHex(tag.getColorHex(), OmarchyTheme.ACCENT);
            addRowHtml(content, "ТЕГ", "<span style='color:" + htmlColor(tagColor) + "'>■</span> "
                    + escapeHtml(tag.getName()) + " <span style='color:#657080'>"
                    + escapeHtml(tag.getColorHex()) + "</span>");
        }

        if (task.getParentId() != null) {
            String parentName = "ID " + task.getParentId();
            try {
                parentName = taskService.findById(task.getParentId())
                        .map(Task::getName)
                        .orElse(parentName);
            } catch (DataAccessException e) {
                log.error("Не удалось загрузить родителя задачи {}", task.getId(), e);
            }
            addRow(content, "РОДИТЕЛЬ", parentName);
        }

        try {
            List<Task> children = taskService.findChildren(task.getId());
            if (!children.isEmpty()) {
                StringBuilder text = new StringBuilder("<div style='width:250px'>");
                int limit = Math.min(children.size(), 6);
                for (int i = 0; i < limit; i++) {
                    Task child = children.get(i);
                    if (i > 0) {
                        text.append("<br>");
                    }
                    Color childColor = OmarchyTheme.statusColor(child.getStatus());
                    text.append("<span style='color:").append(htmlColor(childColor)).append("'>●</span> ")
                            .append(escapeHtml(child.getName()))
                            .append(" <span style='color:#657080'>").append(child.getStatus().name()).append("</span>");
                }
                if (children.size() > limit) {
                    text.append("<br>… ещё ").append(children.size() - limit);
                }
                text.append("</div>");
                addRowHtml(content, "ПОДЗАДАЧИ (" + children.size() + ")", text.toString());
            }
        } catch (DataAccessException e) {
            log.error("Не удалось загрузить подзадачи задачи {}", task.getId(), e);
        }

        addRow(content, "СОЗДАНА", task.getCreatedAt() == null ? "—" : task.getCreatedAt().format(DATE_TIME));
        addRow(content, "ИЗМЕНЕНА", task.getUpdatedAt() == null ? "—" : task.getUpdatedAt().format(DATE_TIME));

        if (task.getDescription() != null && !task.getDescription().isBlank()) {
            String description = escapeHtml(task.getDescription()).replace("\n", "<br>");
            addRowHtml(content, "ОПИСАНИЕ", "<div style='width:250px'>" + description + "</div>");
        }

        if (onEdit != null) {
            content.add(Box.createVerticalStrut(4));
            JButton editButton = OmarchyTheme.compactButton("ИЗМЕНИТЬ", OmarchyTheme.ButtonKind.PRIMARY);
            editButton.setAlignmentX(Component.LEFT_ALIGNMENT);
            editButton.addActionListener(e -> {
                popup.setVisible(false);
                onEdit.accept(task.getId());
            });
            content.add(editButton);
        }

        Dimension preferred = content.getPreferredSize();
        content.setPreferredSize(new Dimension(292, preferred.height));
        popup.add(content);
        popup.show(invoker, x, y);
    }

    private static void addRow(JPanel parent, String labelText, String value) {
        addRowHtml(parent, labelText, escapeHtml(value));
    }

    private static void addRowHtml(JPanel parent, String labelText, String valueHtml) {
        JLabel label = new JLabel(labelText);
        label.setFont(OmarchyTheme.mono(Font.BOLD, 9));
        label.setForeground(OmarchyTheme.TEXT_FAINT);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        parent.add(label);

        JLabel value = new JLabel("<html><div style='width:258px'>" + valueHtml + "</div></html>");
        value.setFont(OmarchyTheme.sans(Font.PLAIN, 11));
        value.setForeground(OmarchyTheme.TEXT_DIM);
        value.setAlignmentX(Component.LEFT_ALIGNMENT);
        value.setBorder(new EmptyBorder(2, 0, 8, 0));
        parent.add(value);
    }

    private static String htmlColor(Color color) {
        return String.format("#%06X", color.getRGB() & 0xFFFFFF);
    }

    private static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
