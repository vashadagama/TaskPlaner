package app.ui;

import app.model.Task;
import app.model.TaskStatus;
import app.model.TaskTree;
import app.service.GraphService;
import app.service.TaskFilter;
import app.service.TaskService;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.LongConsumer;

public class TaskSidebar extends JPanel {

    public interface TreeActions {
        void selectTree(long treeId);

        void createTree();

        void deleteTree(long treeId);

        void mergeIntoMain(long treeId);
    }

    private record TreeItem(Long id, String name, boolean main) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static final String ALL_STATUSES = "Все статусы";
    private static final String ALL_TAGS = "Все теги";
    private static final String[] DUE_LABELS = {
            "Любой срок", "Просрочено", "Сегодня", "На этой неделе", "Без срока"
    };
    private static final TaskFilter.Due[] DUE_VALUES = {
            TaskFilter.Due.ANY,
            TaskFilter.Due.OVERDUE,
            TaskFilter.Due.TODAY,
            TaskFilter.Due.THIS_WEEK,
            TaskFilter.Due.NO_DEADLINE
    };
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("dd.MM HH:mm");

    private final TaskService taskService;
    private final GraphService graphService;
    private final LongConsumer onTaskSelected;
    private final JTextField searchField;
    private final JComboBox<String> statusCombo;
    private final JComboBox<String> tagCombo;
    private final JComboBox<String> dueCombo;
    private final JPanel listPanel;
    private final JLabel summaryLabel;
    private JComboBox<TreeItem> treeCombo;
    private JButton deleteTreeButton;
    private JButton mergeTreeButton;
    private Long selectedTreeId;
    private boolean updatingTreeCombo;
    private boolean updatingTagCombo;

    public TaskSidebar(TaskService taskService, GraphService graphService, LongConsumer onTaskSelected) {
        this(taskService, graphService, onTaskSelected, null);
    }

    public TaskSidebar(
            TaskService taskService,
            GraphService graphService,
            LongConsumer onTaskSelected,
            TreeActions treeActions
    ) {
        this.taskService = taskService;
        this.graphService = graphService;
        this.onTaskSelected = onTaskSelected;

        setLayout(new BorderLayout());
        setPreferredSize(new Dimension(250, 0));
        setBackground(OmarchyTheme.SURFACE);
        setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createMatteBorder(0, 0, 0, 1, OmarchyTheme.BORDER),
                new EmptyBorder(12, 12, 10, 12)
        ));

        searchField = OmarchyTheme.textField(18);
        searchField.setToolTipText("Поиск задачи по названию");
        searchField.setAlignmentX(Component.LEFT_ALIGNMENT);
        searchField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));

        statusCombo = new JComboBox<>();
        DefaultComboBoxModel<String> statusModel = new DefaultComboBoxModel<>();
        statusModel.addElement(ALL_STATUSES);
        for (TaskStatus status : TaskStatus.values()) {
            statusModel.addElement(status.name());
        }
        statusCombo.setModel(statusModel);
        OmarchyTheme.styleCombo(statusCombo);
        statusCombo.setAlignmentX(Component.LEFT_ALIGNMENT);
        statusCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));

        tagCombo = new JComboBox<>();
        tagCombo.addItem(ALL_TAGS);
        OmarchyTheme.styleCombo(tagCombo);
        tagCombo.setAlignmentX(Component.LEFT_ALIGNMENT);
        tagCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));

        dueCombo = new JComboBox<>(DUE_LABELS);
        OmarchyTheme.styleCombo(dueCombo);
        dueCombo.setAlignmentX(Component.LEFT_ALIGNMENT);
        dueCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));

        summaryLabel = new JLabel("READY 0  ·  BLOCKED 0");
        summaryLabel.setFont(OmarchyTheme.mono(Font.PLAIN, 10));
        summaryLabel.setForeground(OmarchyTheme.TEXT_FAINT);

        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel heading = new JPanel(new BorderLayout());
        heading.setOpaque(false);
        heading.setAlignmentX(Component.LEFT_ALIGNMENT);
        heading.setMaximumSize(new Dimension(Integer.MAX_VALUE, 20));
        JLabel title = new JLabel("ОЧЕРЕДЬ");
        title.setFont(OmarchyTheme.mono(Font.BOLD, 12));
        title.setForeground(OmarchyTheme.ACCENT);
        heading.add(title, BorderLayout.WEST);
        heading.add(summaryLabel, BorderLayout.EAST);
        top.add(heading);
        top.add(Box.createVerticalStrut(8));

        if (taskService.supportsTrees() && treeActions != null) {
            buildTreeSection(top, treeActions);
            top.add(Box.createVerticalStrut(8));
        }

        addFilterLabel(top, "ПОИСК");
        top.add(searchField);
        top.add(Box.createVerticalStrut(6));

        addFilterLabel(top, "СТАТУС");
        top.add(statusCombo);
        top.add(Box.createVerticalStrut(6));

        addFilterLabel(top, "ТЕГ");
        top.add(tagCombo);
        top.add(Box.createVerticalStrut(6));

        addFilterLabel(top, "СРОК");
        top.add(dueCombo);
        top.add(Box.createVerticalStrut(10));

        listPanel = new JPanel();
        listPanel.setOpaque(false);
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));

        JScrollPane scrollPane = new JScrollPane(listPanel);
        OmarchyTheme.styleScrollPane(scrollPane);
        scrollPane.getViewport().setBackground(OmarchyTheme.SURFACE);
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.setBorder(javax.swing.BorderFactory.createEmptyBorder());
        scrollPane.setOpaque(false);

        add(top, BorderLayout.NORTH);
        add(scrollPane, BorderLayout.CENTER);

        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                rebuildList();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                rebuildList();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                rebuildList();
            }
        });
        statusCombo.addActionListener(e -> rebuildList());
        dueCombo.addActionListener(e -> rebuildList());
        tagCombo.addActionListener(e -> {
            if (!updatingTagCombo) {
                rebuildList();
            }
        });
    }

    private void addFilterLabel(JPanel parent, String text) {
        JLabel label = new JLabel(text);
        label.setFont(OmarchyTheme.mono(Font.BOLD, 9));
        label.setForeground(OmarchyTheme.TEXT_FAINT);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setBorder(new EmptyBorder(0, 1, 3, 0));
        parent.add(label);
    }

    private void buildTreeSection(JPanel parent, TreeActions actions) {
        addFilterLabel(parent, "ДЕРЕВЬЯ");

        treeCombo = new JComboBox<>();
        OmarchyTheme.styleCombo(treeCombo);
        treeCombo.setAlignmentX(Component.LEFT_ALIGNMENT);
        treeCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        treeCombo.setToolTipText("Выберите дерево — холст перейдёт к его «НАЧАЛО»");
        treeCombo.addActionListener(e -> {
            if (updatingTreeCombo) {
                return;
            }
            TreeItem item = (TreeItem) treeCombo.getSelectedItem();
            if (item == null) {
                return;
            }
            selectedTreeId = item.id();
            updateTreeButtons();
            actions.selectTree(item.id());
        });
        parent.add(treeCombo);
        parent.add(Box.createVerticalStrut(5));

        JPanel buttons = new JPanel(new GridLayout(1, 3, 4, 0));
        buttons.setOpaque(false);
        buttons.setAlignmentX(Component.LEFT_ALIGNMENT);
        buttons.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));

        JButton addButton = OmarchyTheme.compactButton("+ ДЕРЕВО", OmarchyTheme.ButtonKind.SECONDARY);
        addButton.setToolTipText("Создать дополнительное дерево задач");
        addButton.addActionListener(e -> actions.createTree());

        deleteTreeButton = OmarchyTheme.compactButton("УДАЛИТЬ", OmarchyTheme.ButtonKind.SECONDARY);
        deleteTreeButton.setToolTipText("Удалить выбранное дерево вместе с его задачами");
        deleteTreeButton.addActionListener(e -> {
            if (selectedTreeId != null) {
                actions.deleteTree(selectedTreeId);
            }
        });

        mergeTreeButton = OmarchyTheme.compactButton("→ НАЧАЛО", OmarchyTheme.ButtonKind.SECONDARY);
        mergeTreeButton.setToolTipText("Слить выбранное дерево с основным деревом «НАЧАЛО»");
        mergeTreeButton.addActionListener(e -> {
            if (selectedTreeId != null) {
                actions.mergeIntoMain(selectedTreeId);
            }
        });

        buttons.add(addButton);
        buttons.add(deleteTreeButton);
        buttons.add(mergeTreeButton);
        parent.add(buttons);
        updateTreeButtons();
    }

    public void setSelectedTree(Long treeId) {
        this.selectedTreeId = treeId;
        if (treeCombo == null) {
            return;
        }
        updatingTreeCombo = true;
        try {
            for (int i = 0; i < treeCombo.getItemCount(); i++) {
                TreeItem item = treeCombo.getItemAt(i);
                if (item.id().equals(treeId)) {
                    treeCombo.setSelectedIndex(i);
                    break;
                }
            }
        } finally {
            updatingTreeCombo = false;
        }
        updateTreeButtons();
    }

    public Long getSelectedTreeId() {
        return selectedTreeId;
    }

    private void refreshTrees() {
        if (treeCombo == null) {
            return;
        }
        List<TaskTree> trees = taskService.findAllTrees();
        updatingTreeCombo = true;
        try {
            DefaultComboBoxModel<TreeItem> model = new DefaultComboBoxModel<>();
            TreeItem selected = null;
            TreeItem main = null;
            for (TaskTree tree : trees) {
                TreeItem item = new TreeItem(tree.id(), tree.name(), tree.main());
                model.addElement(item);
                if (tree.main()) {
                    main = item;
                }
                if (tree.id().equals(selectedTreeId)) {
                    selected = item;
                }
            }
            treeCombo.setModel(model);
            TreeItem target = selected != null ? selected : main != null ? main : (model.getSize() > 0 ? model.getElementAt(0) : null);
            if (target != null) {
                treeCombo.setSelectedItem(target);
                selectedTreeId = target.id();
            } else {
                selectedTreeId = null;
            }
        } finally {
            updatingTreeCombo = false;
        }
        updateTreeButtons();
    }

    private void updateTreeButtons() {
        TreeItem selected = treeCombo == null ? null : (TreeItem) treeCombo.getSelectedItem();
        boolean canModify = selected != null && !selected.main();
        if (deleteTreeButton != null) {
            deleteTreeButton.setEnabled(canModify);
        }
        if (mergeTreeButton != null) {
            mergeTreeButton.setEnabled(canModify);
        }
    }

    public void refresh() {
        refreshTrees();
        List<Task> all = taskService.findAll();
        Set<String> tags = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Task task : all) {
            if (task.getTag() != null && task.getTag().getName() != null && !task.getTag().getName().isBlank()) {
                tags.add(task.getTag().getName());
            }
        }
        String selectedTag = (String) tagCombo.getSelectedItem();
        updatingTagCombo = true;
        DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
        model.addElement(ALL_TAGS);
        for (String tag : tags) {
            model.addElement(tag);
        }
        tagCombo.setModel(model);
        tagCombo.setSelectedIndex(0);
        if (selectedTag != null) {
            for (int i = 0; i < model.getSize(); i++) {
                if (selectedTag.equals(model.getElementAt(i))) {
                    tagCombo.setSelectedIndex(i);
                    break;
                }
            }
        }
        updatingTagCombo = false;
        rebuildList();
    }

    private void rebuildList() {
        if (updatingTagCombo) {
            return;
        }
        TaskFilter filter = buildFilter();
        List<Task> ready = graphService.getReadyTasks().stream().filter(filter).toList();
        List<Task> blocked = graphService.getBlockedTasks().stream().filter(filter).toList();

        summaryLabel.setText("READY " + ready.size() + "  ·  BLOCKED " + blocked.size());
        listPanel.removeAll();
        addSection("READY", ready, OmarchyTheme.GREEN, false);
        listPanel.add(Box.createVerticalStrut(12));
        addSection("BLOCKED", blocked, OmarchyTheme.RED, true);
        listPanel.add(Box.createVerticalGlue());
        listPanel.revalidate();
        listPanel.repaint();
    }

    private TaskFilter buildFilter() {
        TaskStatus status = null;
        if (statusCombo.getSelectedIndex() > 0) {
            status = TaskStatus.valueOf((String) statusCombo.getSelectedItem());
        }
        String tag = tagCombo.getSelectedIndex() <= 0 ? null : (String) tagCombo.getSelectedItem();
        int dueIndex = Math.max(0, dueCombo.getSelectedIndex());
        return new TaskFilter(status, tag, DUE_VALUES[dueIndex], searchField.getText());
    }

    private void addSection(String title, List<Task> tasks, Color color, boolean blocked) {
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.setMaximumSize(new Dimension(Integer.MAX_VALUE, 18));

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(OmarchyTheme.mono(Font.BOLD, 10));
        titleLabel.setForeground(color);

        JLabel countLabel = new JLabel(String.format("%02d", tasks.size()));
        countLabel.setFont(OmarchyTheme.mono(Font.BOLD, 10));
        countLabel.setForeground(color);

        header.add(titleLabel, BorderLayout.WEST);
        header.add(countLabel, BorderLayout.EAST);
        listPanel.add(header);
        listPanel.add(Box.createVerticalStrut(6));

        if (tasks.isEmpty()) {
            JLabel empty = new JLabel("Нет задач");
            empty.setFont(OmarchyTheme.sans(Font.PLAIN, 10));
            empty.setForeground(OmarchyTheme.TEXT_FAINT);
            empty.setAlignmentX(Component.LEFT_ALIGNMENT);
            empty.setBorder(new EmptyBorder(3, 2, 3, 2));
            listPanel.add(empty);
            return;
        }

        for (Task task : tasks) {
            QueueCard card = new QueueCard(task, blocked);
            card.setAlignmentX(Component.LEFT_ALIGNMENT);
            listPanel.add(card);
            listPanel.add(Box.createVerticalStrut(6));
        }
    }

    private final class QueueCard extends JPanel {

        private final Task task;
        private final boolean blocked;
        private boolean hover;

        private QueueCard(Task task, boolean blocked) {
            this.task = task;
            this.blocked = blocked;
            setOpaque(false);
            setLayout(null);
            setPreferredSize(new Dimension(250, 54));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 54));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText("<html><b>" + escapeHtml(task.getName()) + "</b><br>"
                    + task.getStatus() + " · P" + task.getPriority()
                    + (task.getTargetTime() == null ? " · без срока" : " · " + task.getTargetTime().format(SHORT_DATE))
                    + (task.getTag() == null ? "" : " · " + escapeHtml(task.getTag().getName()))
                    + "</html>");
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        onTaskSelected.accept(task.getId());
                    }
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int width = getWidth();
            int height = getHeight();
            RoundRectangle2D.Double shape = new RoundRectangle2D.Double(0, 0, width - 1, height - 1, 10, 10);
            g2.setColor(hover ? OmarchyTheme.SURFACE_3 : OmarchyTheme.SURFACE_2);
            g2.fill(shape);
            g2.setColor(hover ? OmarchyTheme.ACCENT : OmarchyTheme.BORDER);
            g2.draw(shape);

            Color statusColor = task.getStatus() == TaskStatus.TODO
                    ? (blocked ? OmarchyTheme.RED : OmarchyTheme.GREEN)
                    : OmarchyTheme.statusColor(task.getStatus());
            g2.setColor(statusColor);
            g2.fillRoundRect(0, 7, 3, height - 14, 3, 3);

            int textX = 13;
            int maxWidth = width - 26;
            String title = (task.isSubtask() ? "• " : "") + task.getName();
            g2.setFont(OmarchyTheme.sans(Font.BOLD, 11));
            FontMetrics titleMetrics = g2.getFontMetrics();
            g2.setColor(OmarchyTheme.TEXT);
            g2.drawString(OmarchyTheme.ellipsize(title, titleMetrics, maxWidth), textX, 21);

            g2.setFont(OmarchyTheme.mono(Font.BOLD, 9));
            String priority = "P" + task.getPriority();
            int priorityWidth = g2.getFontMetrics().stringWidth(priority);
            g2.setColor(OmarchyTheme.TEXT_FAINT);
            g2.drawString(priority, width - 12 - priorityWidth, 39);

            Color tagColor = task.getTag() == null
                    ? OmarchyTheme.TEXT_FAINT
                    : OmarchyTheme.parseHex(task.getTag().getColorHex(), OmarchyTheme.ACCENT);
            g2.setColor(tagColor);
            g2.fillOval(textX, 31, 6, 6);

            if (task.getTargetTime() != null) {
                boolean overdue = task.getTargetTime().isBefore(LocalDateTime.now())
                        && task.getStatus() != TaskStatus.DONE
                        && task.getStatus() != TaskStatus.CANCELLED;
                g2.setFont(OmarchyTheme.mono(Font.PLAIN, 9));
                g2.setColor(overdue ? OmarchyTheme.ORANGE : OmarchyTheme.TEXT_FAINT);
                int dueMax = Math.max(20, width - 22 - textX - priorityWidth - 14);
                String due = OmarchyTheme.ellipsize(task.getTargetTime().format(SHORT_DATE),
                        g2.getFontMetrics(), dueMax);
                g2.drawString(due, textX + 11, 39);
            }

            g2.dispose();
        }
    }

    private static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
