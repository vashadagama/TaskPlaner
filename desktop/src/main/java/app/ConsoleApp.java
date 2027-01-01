package app;

import app.db.DatabaseConfig;
import app.db.DatabaseMigrator;
import app.db.JdbcTransaction;
import app.exception.DataAccessException;
import app.exception.ValidationException;
import app.model.Task;
import app.model.DependencyKind;
import app.model.TaskDependency;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.repository.DependencyRepository;
import app.repository.EntryRepository;
import app.repository.ExitRepository;
import app.repository.JdbcExitRepository;
import app.repository.JdbcEntryRepository;
import app.repository.JdbcDependencyRepository;
import app.repository.JdbcLayoutRepository;
import app.repository.JdbcTaskRepository;
import app.repository.LayoutRepository;
import app.repository.TaskRepository;
import app.repository.TransactionRunner;
import app.service.GraphService;
import app.service.TaskService;
import org.sqlite.SQLiteDataSource;

import java.io.PrintStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;
import java.util.function.Function;
import java.util.stream.Collectors;

public class ConsoleApp {

    private static final DateTimeFormatter INPUT_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter OUTPUT_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int[] TASK_WIDTHS = {20, 26, 11, 6, 16, 19};
    private static final String[] TASK_HEADERS = {"ID", "Название", "Статус", "Приор.", "Тег", "Срок"};

    private final TaskService taskService;
    private final GraphService graphService;
    private final Scanner scanner;
    private final PrintStream out;

    public ConsoleApp(TaskService taskService, GraphService graphService, Scanner scanner, PrintStream out) {
        this.taskService = taskService;
        this.graphService = graphService;
        this.scanner = scanner;
        this.out = out;
    }

    public static void main(String[] args) {
        DatabaseConfig config = DatabaseConfig.fromEnv();
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl(config.jdbcUrl());

        new DatabaseMigrator(dataSource).migrate();

        TaskRepository taskRepository = new JdbcTaskRepository(dataSource);
        DependencyRepository dependencyRepository = new JdbcDependencyRepository(dataSource);
        LayoutRepository layoutRepository = new JdbcLayoutRepository(dataSource);
        app.repository.TreeRepository treeRepository = new app.repository.JdbcTreeRepository(dataSource);
        TransactionRunner transactionRunner = new JdbcTransaction(dataSource);

        ExitRepository exitRepository = new JdbcExitRepository(dataSource);
        EntryRepository entryRepository = new JdbcEntryRepository(dataSource);
        TaskService taskService = new TaskService(
                taskRepository,
                dependencyRepository,
                layoutRepository,
                treeRepository,
                exitRepository,
                entryRepository,
                transactionRunner
        );
        GraphService graphService = new GraphService(taskRepository, dependencyRepository);

        try (Scanner scanner = new Scanner(System.in)) {
            new ConsoleApp(taskService, graphService, scanner, System.out).run();
        }
    }

    public void run() {
        boolean running = true;
        while (running) {
            printMenu();
            String choice = readLine("Выберите пункт: ");
            if (choice == null) {
                out.println();
                out.println("Ввод завершён.");
                break;
            }
            try {
                switch (choice) {
                    case "1" -> listTasks();
                    case "2" -> addTask();
                    case "3" -> changeStatus();
                    case "4" -> addDependency();
                    case "5" -> removeDependency();
                    case "6" -> readyTasks();
                    case "7" -> blockedTasks();
                    case "8" -> deleteTask();
                    case "9" -> changeDependencyKind();
                    case "0" -> {
                        out.println("Выход из программы.");
                        running = false;
                    }
                    default -> out.println("Неизвестный пункт меню. Введите число от 0 до 9.");
                }
            } catch (ValidationException | DataAccessException e) {
                out.println("Ошибка: " + e.getMessage());
            } catch (IllegalArgumentException e) {
                out.println("Ошибка ввода: " + e.getMessage());
            } catch (Exception e) {
                out.println("Ошибка: " + e.getMessage());
            }
            out.println();
        }
    }

    private void printMenu() {
        out.println("===== Task-manager =====");
        out.println("1. Список задач");
        out.println("2. Добавить задачу");
        out.println("3. Изменить статус");
        out.println("4. Добавить зависимость");
        out.println("5. Удалить зависимость");
        out.println("6. Готовые задачи");
        out.println("7. Заблокированные задачи");
        out.println("8. Удалить задачу");
        out.println("9. Изменить тип зависимости (обязательная/альтернативная/необязательная)");
        out.println("0. Выход");
    }

    private void listTasks() {
        printTasks("Список задач", taskService.findAll());
    }

    private void addTask() {
        String name = valueOrEmpty(readLine("Название задачи: "));
        String description = valueOrEmpty(readLine("Описание (можно пустое): "));
        String tagName = readLine("Название тега (Enter — Общее): ");
        if (tagName == null || tagName.isBlank()) {
            tagName = "Общее";
        }
        String color = readLine("Цвет тега #RRGGBB (Enter — #3B82F6): ");
        if (color == null || color.isBlank()) {
            color = "#3B82F6";
        }
        int priority = parsePriority(readLine("Приоритет 0..10 (Enter — 0): "));
        LocalDateTime targetTime = parseTargetTime(readLine("Срок yyyy-MM-dd HH:mm (Enter — без срока): "));

        Task task = taskService.createTask(name, description, new TaskTag(tagName, color), priority, targetTime);
        out.println("Задача создана: id=" + task.getId() + ", название=\"" + task.getName() + "\"");
    }

    private void changeStatus() {
        printTasks("Текущие задачи", taskService.findAll());
        long id = readId("ID задачи: ");
        TaskStatus status = parseStatus(readLine("Новый статус (TODO/IN_PROGRESS/DONE/CANCELLED или 1-4): "));
        Task updated = taskService.changeStatus(id, status);
        out.println("Статус задачи " + updated.getId() + " изменён на " + updated.getStatus());
    }

    private void addDependency() {
        printTasks("Текущие задачи", taskService.findAll());
        out.println("Ребро from -> to: from — предшественник, to — задача, зависящая от него.");
        long fromId = readId("ID предшественника (from): ");
        long toId = readId("ID зависимой задачи (to): ");
        DependencyKind kind = parseDependencyKind(
                readLine("Тип (R — обязательная (И), A — альтернативная (ИЛИ), "
                        + "O — необязательная, Enter — обязательная): "));
        taskService.addDependency(fromId, toId, kind);
        out.println(switch (kind) {
            case REQUIRED -> "Зависимость добавлена: ";
            case ALTERNATIVE -> "Альтернативная зависимость добавлена (ИЛИ, штрихпунктир): ";
            case OPTIONAL -> "Необязательная зависимость добавлена (пунктир): ";
        } + fromId + " -> " + toId);
    }

    private void changeDependencyKind() {
        printDependencies();
        long fromId = readId("ID предшественника (from): ");
        long toId = readId("ID зависимой задачи (to): ");
        DependencyKind kind = parseDependencyKind(
                readLine("Новый тип (R — обязательная, A — альтернативная (ИЛИ), "
                        + "O — необязательная): "));
        taskService.setDependencyKind(fromId, toId, kind);
        out.println("Тип зависимости " + fromId + " -> " + toId + " изменён на " + kind);
    }

    private DependencyKind parseDependencyKind(String raw) {
        if (raw == null || raw.isBlank()) {
            return DependencyKind.REQUIRED;
        }
        String normalized = raw.trim().toUpperCase();
        if (normalized.equals("R") || normalized.equals("REQUIRED")
                || normalized.equals("ОБЯЗАТЕЛЬНАЯ") || normalized.equals("1")) {
            return DependencyKind.REQUIRED;
        }
        if (normalized.equals("A") || normalized.equals("ALT") || normalized.equals("ALTERNATIVE")
                || normalized.equals("АЛЬТЕРНАТИВНАЯ") || normalized.equals("АЛЬТ")
                || normalized.equals("ИЛИ") || normalized.equals("3")) {
            return DependencyKind.ALTERNATIVE;
        }
        if (normalized.equals("O") || normalized.equals("OPTIONAL")
                || normalized.equals("НЕОБЯЗАТЕЛЬНАЯ") || normalized.equals("2")) {
            return DependencyKind.OPTIONAL;
        }
        throw new IllegalArgumentException("Неизвестный тип зависимости: " + raw);
    }

    private void removeDependency() {
        printDependencies();
        long fromId = readId("ID предшественника (from): ");
        long toId = readId("ID зависимой задачи (to): ");
        taskService.removeDependency(fromId, toId);
        out.println("Зависимость удалена: " + fromId + " -> " + toId);
    }

    private void readyTasks() {
        printTasks("Готовые задачи", graphService.getReadyTasks());
    }

    private void blockedTasks() {
        printTasks("Заблокированные задачи", graphService.getBlockedTasks());
    }

    private void deleteTask() {
        printTasks("Удаление задачи", taskService.findAll());
        long id = readId("ID задачи для удаления: ");
        taskService.deleteTask(id);
        out.println("Задача удалена: " + id);
    }

    private void printTasks(String title, List<Task> tasks) {
        out.println();
        out.println("=== " + title + " (" + tasks.size() + ") ===");
        if (tasks.isEmpty()) {
            out.println("Задач нет.");
            return;
        }
        out.println(separator(TASK_WIDTHS));
        printRow(TASK_HEADERS, TASK_WIDTHS);
        out.println(separator(TASK_WIDTHS));
        for (Task task : tasks) {
            String tag = task.getTag() == null
                    ? "-"
                    : task.getTag().getName() + " (" + task.getTag().getColorHex() + ")";
            String target = task.getTargetTime() == null
                    ? "-"
                    : task.getTargetTime().format(OUTPUT_DATE_TIME);
            printRow(new String[]{
                    String.valueOf(task.getId()),
                    task.getName(),
                    task.getStatus().name(),
                    String.valueOf(task.getPriority()),
                    tag,
                    target
            }, TASK_WIDTHS);
        }
        out.println(separator(TASK_WIDTHS));
    }

    private void printDependencies() {
        List<TaskDependency> dependencies = taskService.findAllDependencies();
        out.println();
        out.println("=== Зависимости (" + dependencies.size() + ") ===");
        if (dependencies.isEmpty()) {
            out.println("Зависимостей нет.");
            return;
        }
        int[] widths = {18, 18, 20, 20, 12};
        String[] headers = {"From ID", "To ID", "Предшественник", "Зависимая задача", "Тип"};
        Map<Long, Task> tasksById = taskService.findAll().stream()
                .collect(Collectors.toMap(Task::getId, Function.identity()));

        out.println(separator(widths));
        printRow(headers, widths);
        out.println(separator(widths));
        for (TaskDependency dependency : dependencies) {
            Task from = tasksById.get(dependency.fromId());
            Task to = tasksById.get(dependency.toId());
            printRow(new String[]{
                    String.valueOf(dependency.fromId()),
                    String.valueOf(dependency.toId()),
                    from != null ? from.getName() : "?",
                    to != null ? to.getName() : "?",
                    dependency.kind().name()
            }, widths);
        }
        out.println(separator(widths));
    }

    private void printRow(String[] cells, int[] widths) {
        StringBuilder row = new StringBuilder("|");
        for (int i = 0; i < widths.length; i++) {
            row.append(' ').append(pad(cells[i], widths[i])).append(" |");
        }
        out.println(row);
    }

    private static String pad(String value, int width) {
        String text = value == null ? "" : value;
        if (text.length() > width) {
            text = text.substring(0, width - 1) + "…";
        }
        return String.format(Locale.ROOT, "%-" + width + "s", text);
    }

    private static String separator(int[] widths) {
        StringBuilder line = new StringBuilder("+");
        for (int width : widths) {
            line.append("-".repeat(width + 2)).append('+');
        }
        return line.toString();
    }

    private String readLine(String prompt) {
        out.print(prompt);
        out.flush();
        if (!scanner.hasNextLine()) {
            return null;
        }
        return scanner.nextLine().trim();
    }

    private static String valueOrEmpty(String value) {
        return value == null ? "" : value;
    }

    private long readId(String prompt) {
        String raw = readLine(prompt);
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("ID не введён");
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("ID должен быть целым числом: " + raw);
        }
    }

    private int parsePriority(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Приоритет должен быть целым числом от 0 до 10");
        }
    }

    private LocalDateTime parseTargetTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw, INPUT_DATE_TIME);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Неверный формат срока. Пример: 2026-12-31 18:00");
        }
    }

    private TaskStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Статус не введён");
        }
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "1", "TODO" -> TaskStatus.TODO;
            case "2", "IN_PROGRESS" -> TaskStatus.IN_PROGRESS;
            case "3", "DONE" -> TaskStatus.DONE;
            case "4", "CANCELLED" -> TaskStatus.CANCELLED;
            default -> throw new IllegalArgumentException(
                    "Неизвестный статус: " + raw + ". Допустимо: TODO, IN_PROGRESS, DONE, CANCELLED или 1-4"
            );
        };
    }
}
