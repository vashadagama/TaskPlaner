package app;

import app.db.DatabaseMigrator;
import app.db.JdbcTransaction;
import app.model.Task;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.repository.DependencyRepository;
import app.repository.JdbcDependencyRepository;
import app.repository.JdbcLayoutRepository;
import app.repository.JdbcTaskRepository;
import app.repository.LayoutRepository;
import app.repository.TaskRepository;
import app.repository.TransactionRunner;
import app.service.GraphService;
import app.service.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Scanner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleAppTest {

    @TempDir
    Path tempDir;

    private TaskService taskService;
    private GraphService graphService;
    private DependencyRepository dependencyRepository;

    @BeforeEach
    void setUp() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("console.db").toAbsolutePath());
        new DatabaseMigrator(dataSource).migrate();

        TaskRepository taskRepository = new JdbcTaskRepository(dataSource);
        dependencyRepository = new JdbcDependencyRepository(dataSource);
        LayoutRepository layoutRepository = new JdbcLayoutRepository(dataSource);
        TransactionRunner transactionRunner = new JdbcTransaction(dataSource);

        taskService = new TaskService(taskRepository, dependencyRepository, layoutRepository, transactionRunner);
        graphService = new GraphService(taskRepository, dependencyRepository);
    }

    @Test
    void addsTaskThroughConsole() {
        String input = String.join("\n",
                "2",
                "Проверить сборку",
                "Описание задачи",
                "Работа",
                "#3B82F6",
                "7",
                "2027-01-15 18:00",
                "0",
                ""
        );

        String output = runConsole(input);

        List<Task> tasks = taskService.findAll();
        assertEquals(1, tasks.size());
        Task task = tasks.getFirst();
        assertEquals("Проверить сборку", task.getName());
        assertEquals("Описание задачи", task.getDescription());
        assertEquals("Работа", task.getTag().getName());
        assertEquals("#3B82F6", task.getTag().getColorHex());
        assertEquals(7, task.getPriority());
        assertEquals(LocalDateTime.of(2027, 1, 15, 18, 0), task.getTargetTime());
        assertEquals(TaskStatus.TODO, task.getStatus());
        assertTrue(output.contains("Задача создана"));
        assertTrue(output.contains("Выход из программы"));
    }

    @Test
    void changesStatusAndManagesDependenciesThroughConsole() {
        TaskTag tag = new TaskTag("Работа", "#3B82F6");
        Task a = taskService.createTask("A", "", tag, 1, null);
        Task b = taskService.createTask("B", "", tag, 5, null);
        Task c = taskService.createTask("C", "", tag, 3, null);

        String input = String.join("\n",
                "3", String.valueOf(a.getId()), "DONE",
                "4", String.valueOf(a.getId()), String.valueOf(b.getId()), "",
                "4", String.valueOf(b.getId()), String.valueOf(c.getId()), "",
                "6",
                "7",
                "5", String.valueOf(b.getId()), String.valueOf(c.getId()),
                "6",
                "0",
                ""
        );

        String output = runConsole(input);

        assertEquals(TaskStatus.DONE, taskService.findById(a.getId()).orElseThrow().getStatus());
        assertEquals(1, dependencyRepository.findAll().size());
        assertTrue(output.contains("Статус задачи"));
        assertTrue(output.contains("Зависимость добавлена"));
        assertTrue(output.contains("=== Готовые задачи (1) ==="));
        assertTrue(output.contains("=== Заблокированные задачи (1) ==="));
        assertTrue(output.contains("Зависимость удалена"));
    }

    @Test
    void rejectsCycleWithErrorMessage() {
        TaskTag tag = new TaskTag("Работа", "#3B82F6");
        Task a = taskService.createTask("A", "", tag, 1, null);
        Task b = taskService.createTask("B", "", tag, 1, null);
        taskService.addDependency(a.getId(), b.getId());

        String input = String.join("\n",
                "4", String.valueOf(b.getId()), String.valueOf(a.getId()), "",
                "99",
                "0",
                ""
        );

        String output = runConsole(input);

        assertEquals(1, dependencyRepository.findAll().size());
        assertTrue(output.contains("Ошибка:"));
        assertTrue(output.contains("цикл"));
        assertTrue(output.contains("Неизвестный пункт меню"));
    }

    @Test
    void validationErrorsAreShownWithoutCrashing() {
        String input = String.join("\n",
                "2", "", "", "", "", "", "",
                "3", "999", "DONE",
                "0",
                ""
        );

        String output = runConsole(input);

        assertTrue(taskService.findAll().isEmpty());
        assertTrue(output.contains("Ошибка:"));
        assertNotNull(output);
        assertTrue(output.contains("Задача не найдена"));
    }

    @Test
    void consoleDoesNotAllowCompletingTasksBeforePredecessors() {
        TaskTag tag = new TaskTag("Работа", "#3B82F6");
        Task a = taskService.createTask("A", "", tag, 1, null);
        Task b = taskService.createTask("B", "", tag, 2, null);
        Task c = taskService.createTask("C", "", tag, 3, null);
        taskService.addDependency(a.getId(), b.getId());
        taskService.addDependency(b.getId(), c.getId());

        String input = String.join("\n",
                "3", String.valueOf(b.getId()), "DONE",
                "3", String.valueOf(c.getId()), "DONE",
                "0",
                ""
        );

        String output = runConsole(input);

        assertEquals(TaskStatus.TODO, taskService.findById(a.getId()).orElseThrow().getStatus());
        assertEquals(TaskStatus.TODO, taskService.findById(b.getId()).orElseThrow().getStatus());
        assertEquals(TaskStatus.TODO, taskService.findById(c.getId()).orElseThrow().getStatus());
        assertEquals(2, output.split("Ошибка:", -1).length - 1);
        assertTrue(output.contains("сначала выполните предшественников"));
        assertFalse(output.contains("изменён"));
    }
    @Test
    void addsOptionalDependencyAndTogglesKindThroughConsole() {
        TaskTag tag = new TaskTag("Работа", "#3B82F6");
        Task a = taskService.createTask("A", "", tag, 1, null);
        Task b = taskService.createTask("B", "", tag, 2, null);

        String input = String.join("\n",
                "4", String.valueOf(a.getId()), String.valueOf(b.getId()), "O",
                "9", String.valueOf(a.getId()), String.valueOf(b.getId()), "R",
                "9", String.valueOf(a.getId()), String.valueOf(b.getId()), "O",
                "0",
                ""
        );

        String output = runConsole(input);

        assertTrue(output.contains("Необязательная зависимость добавлена"));
        assertTrue(output.contains("OPTIONAL"));
        assertTrue(output.contains("изменён на REQUIRED"));
        assertTrue(output.contains("изменён на OPTIONAL"));
        assertTrue(dependencyRepository.find(a.getId(), b.getId()).orElseThrow().optional());
    }

    @Test
    void addsAlternativeDependencyAndTogglesKindsThroughConsole() {
        TaskTag tag = new TaskTag("Работа", "#3B82F6");
        Task a = taskService.createTask("A", "", tag, 1, null);
        Task b = taskService.createTask("B", "", tag, 2, null);

        String input = String.join("\n",
                "4", String.valueOf(a.getId()), String.valueOf(b.getId()), "A",
                "9", String.valueOf(a.getId()), String.valueOf(b.getId()), "O",
                "9", String.valueOf(a.getId()), String.valueOf(b.getId()), "R",
                "9", String.valueOf(a.getId()), String.valueOf(b.getId()), "АЛЬТЕРНАТИВНАЯ",
                "0",
                ""
        );

        String output = runConsole(input);

        assertTrue(output.contains("Альтернативная зависимость добавлена"));
        assertTrue(output.contains("ALTERNATIVE"));
        assertTrue(output.contains("изменён на OPTIONAL"));
        assertTrue(output.contains("изменён на REQUIRED"));
        assertTrue(dependencyRepository.find(a.getId(), b.getId()).orElseThrow().alternative());
    }

    @Test
    void deletingTaskThroughConsoleRemovesTaskAndDependencies() {
        TaskTag tag = new TaskTag("Работа", "#3B82F6");
        Task a = taskService.createTask("A", "", tag, 1, null);
        Task b = taskService.createTask("B", "", tag, 2, null);
        Task c = taskService.createTask("C", "", tag, 3, null);
        taskService.addDependency(a.getId(), b.getId());
        taskService.addDependency(b.getId(), c.getId());

        String input = String.join("\n",
                "8", String.valueOf(b.getId()),
                "0",
                ""
        );

        String output = runConsole(input);

        assertTrue(taskService.findById(b.getId()).isEmpty());
        assertTrue(taskService.findById(a.getId()).isPresent());
        assertTrue(taskService.findById(c.getId()).isPresent());
        assertTrue(dependencyRepository.findAll().isEmpty());
        assertTrue(output.contains("Задача удалена"));
        assertTrue(graphService.getReadyTasks().stream().map(Task::getId).toList().contains(c.getId()));
    }

    private String runConsole(String input) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        Scanner scanner = new Scanner(
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                StandardCharsets.UTF_8
        );
        new ConsoleApp(taskService, graphService, scanner, out).run();
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
