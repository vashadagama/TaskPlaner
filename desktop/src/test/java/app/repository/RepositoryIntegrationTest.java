package app.repository;

import app.db.DatabaseMigrator;
import app.db.JdbcTransaction;
import app.model.ArrowRoutePoint;
import app.model.Task;
import app.model.DependencyKind;
import app.model.TaskDependency;
import app.model.TaskPosition;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.model.TaskTree;
import app.service.TaskService;
import app.exception.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepositoryIntegrationTest {

    private JdbcTaskRepository taskRepository;
    private JdbcDependencyRepository dependencyRepository;
    private JdbcLayoutRepository layoutRepository;
    private JdbcTreeRepository treeRepository;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("test.db").toAbsolutePath());
        new DatabaseMigrator(dataSource).migrate();

        taskRepository = new JdbcTaskRepository(dataSource);
        dependencyRepository = new JdbcDependencyRepository(dataSource);
        layoutRepository = new JdbcLayoutRepository(dataSource);
        treeRepository = new JdbcTreeRepository(dataSource);
    }

    @Test
    void createdTaskCanBeFoundById() {
        Task task = task(1001L, "Задача");
        taskRepository.save(task);

        assertEquals(task, taskRepository.findById(1001L).orElseThrow());
    }

    @Test
    void upsertSavesOnlyOneRowWithNewName() {
        Task task = task(1001L, "Старое имя");
        taskRepository.save(task);

        task.setName("Новое имя");
        taskRepository.save(task);

        List<Task> all = taskRepository.findAll();
        assertEquals(1, all.size());
        assertEquals("Новое имя", all.getFirst().getName());
    }

    @Test
    void deletedTaskIsNotFound() {
        taskRepository.save(task(1001L, "Задача"));
        taskRepository.deleteById(1001L);

        assertTrue(taskRepository.findById(1001L).isEmpty());
    }

    @Test
    void parentIdIsPersistedAndUpdated() {
        taskRepository.save(task(1001L, "Родитель"));
        Task child = new Task(
                1002L,
                "Подзадача",
                "Описание",
                new TaskTag("Работа", "#3B82F6"),
                TaskStatus.TODO,
                5,
                LocalDateTime.of(2026, 2, 1, 10, 0),
                LocalDateTime.of(2026, 1, 1, 10, 0),
                1001L
        );
        taskRepository.save(child);

        assertEquals(1001L, taskRepository.findById(1002L).orElseThrow().getParentId());

        Task updated = taskRepository.findById(1002L).orElseThrow();
        updated.setParentId(null);
        taskRepository.save(updated);
        assertNull(taskRepository.findById(1002L).orElseThrow().getParentId());
    }

    @Test
    void deletingTaskCascadesSubtasks() {
        taskRepository.save(task(1001L, "Родитель"));
        taskRepository.save(new Task(
                1002L,
                "Подзадача",
                "Описание",
                new TaskTag("Работа", "#3B82F6"),
                TaskStatus.TODO,
                5,
                null,
                LocalDateTime.of(2026, 1, 1, 10, 0),
                1001L
        ));
        layoutRepository.savePosition(1002L, 10.0, 20.0);

        taskRepository.deleteById(1001L);

        assertTrue(taskRepository.findById(1002L).isEmpty());
        assertTrue(layoutRepository.findPosition(1002L).isEmpty());
    }

    @Test
    void taskServiceCreatesSubtaskAndRejectsMissingParent() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("subtasks.db").toAbsolutePath());
        new DatabaseMigrator(dataSource).migrate();
        TaskService service = new TaskService(
                new JdbcTaskRepository(dataSource),
                new JdbcDependencyRepository(dataSource),
                new JdbcLayoutRepository(dataSource),
                new JdbcTransaction(dataSource)
        );
        Task parent = service.createTask("Родитель", "", new TaskTag("Работа", "#3B82F6"), 1, null);
        Task child = service.createTask("Ребёнок", "", new TaskTag("Работа", "#3B82F6"), 1, null, parent.getId());

        assertEquals(parent.getId(), child.getParentId());
        assertEquals(List.of(parent.getId(), child.getId()), service.findSubtreeIds(parent.getId()));
        assertThrows(ValidationException.class,
                () -> service.createTask("Сирота", "", new TaskTag("Работа", "#3B82F6"), 1, null, 999999L));
    }

    @Test
    void deletingTaskCascadesDependenciesAndPositions() {
        taskRepository.save(task(1001L, "A"));
        taskRepository.save(task(1002L, "B"));
        dependencyRepository.add(1001L, 1002L);
        layoutRepository.savePosition(1001L, 10.0, 20.0);
        layoutRepository.savePosition(1002L, 30.0, 40.0);

        taskRepository.deleteById(1001L);

        assertTrue(dependencyRepository.findAll().isEmpty());
        assertEquals(List.of(new TaskPosition(1002L, 30.0, 40.0)), layoutRepository.findAll());
    }

    @Test
    void dependencyRepositoryReadsAndRemovesEdges() {
        taskRepository.save(task(1001L, "A"));
        taskRepository.save(task(1002L, "B"));
        taskRepository.save(task(1003L, "C"));
        dependencyRepository.add(1001L, 1002L);
        dependencyRepository.add(1003L, 1002L);

        assertEquals(List.of(new TaskDependency(1001L, 1002L), new TaskDependency(1003L, 1002L)),
                dependencyRepository.findAll());
        assertEquals(List.of(1001L, 1003L), dependencyRepository.findPredecessors(1002L));
        assertEquals(List.of(1002L), dependencyRepository.findSuccessors(1001L));

        dependencyRepository.remove(1001L, 1002L);

        assertEquals(List.of(new TaskDependency(1003L, 1002L)), dependencyRepository.findAll());
    }

    @Test
    void dependencyRepositoryRemovesAllEdgesForTask() {
        taskRepository.save(task(1001L, "A"));
        taskRepository.save(task(1002L, "B"));
        taskRepository.save(task(1003L, "C"));
        dependencyRepository.add(1001L, 1002L);
        dependencyRepository.add(1002L, 1001L);
        dependencyRepository.add(1002L, 1003L);

        dependencyRepository.removeAllForTask(1002L);

        assertEquals(List.of(), dependencyRepository.findAll());
        assertTrue(dependencyRepository.findPredecessors(1001L).isEmpty());
        assertTrue(dependencyRepository.findSuccessors(1002L).isEmpty());
    }

    @Test
    void dependencyKindPersistsAndRequiredQueriesFilterOptionalEdges() {
        taskRepository.save(task(1001L, "A"));
        taskRepository.save(task(1002L, "B"));
        taskRepository.save(task(1003L, "C"));
        taskRepository.save(task(1004L, "D"));
        dependencyRepository.add(1001L, 1003L, DependencyKind.REQUIRED);
        dependencyRepository.add(1002L, 1003L, DependencyKind.OPTIONAL);
        dependencyRepository.add(1002L, 1004L, DependencyKind.ALTERNATIVE);

        assertEquals(List.of(1001L, 1002L), dependencyRepository.findPredecessors(1003L));
        assertEquals(List.of(1001L), dependencyRepository.findRequiredPredecessors(1003L));
        assertEquals(List.of(1003L), dependencyRepository.findRequiredSuccessors(1001L));
        assertTrue(dependencyRepository.findRequiredSuccessors(1002L).isEmpty());
        assertTrue(dependencyRepository.find(1002L, 1003L).orElseThrow().optional());
        TaskDependency alternative = dependencyRepository.find(1002L, 1004L).orElseThrow();
        assertTrue(alternative.alternative());
        assertEquals(DependencyKind.ALTERNATIVE, alternative.kind());
        assertTrue(dependencyRepository.findRequiredPredecessors(1004L).isEmpty());
        assertEquals(List.of(1002L), dependencyRepository.findPredecessors(1004L));

        dependencyRepository.updateKind(1002L, 1003L, DependencyKind.REQUIRED);
        assertEquals(List.of(1001L, 1002L), dependencyRepository.findRequiredPredecessors(1003L));
        assertEquals(new TaskDependency(1002L, 1003L, DependencyKind.REQUIRED),
                dependencyRepository.find(1002L, 1003L).orElseThrow());

        dependencyRepository.updateKind(1001L, 1003L, DependencyKind.OPTIONAL);
        assertEquals(List.of(1002L), dependencyRepository.findRequiredPredecessors(1003L));
        assertEquals(new TaskDependency(1001L, 1003L, DependencyKind.OPTIONAL),
                dependencyRepository.find(1001L, 1003L).orElseThrow());
    }

    @Test
    void layoutRepositoryUpsertsFindsAndDeletesPosition() {
        taskRepository.save(task(1001L, "A"));
        layoutRepository.savePosition(1001L, 1.0, 2.0);
        layoutRepository.savePosition(1001L, 3.0, 4.0);

        assertEquals(List.of(new TaskPosition(1001L, 3.0, 4.0)), layoutRepository.findAll());
        assertEquals(new TaskPosition(1001L, 3.0, 4.0),
                layoutRepository.findPosition(1001L).orElseThrow());

        layoutRepository.deletePosition(1001L);

        assertTrue(layoutRepository.findPosition(1001L).isEmpty());
        assertTrue(layoutRepository.findAll().isEmpty());
    }

    @Test
    void taskServiceRejectsCycleWithRealTransactionRunner() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("service.db").toAbsolutePath());
        new DatabaseMigrator(dataSource).migrate();

        JdbcTaskRepository tasks = new JdbcTaskRepository(dataSource);
        JdbcDependencyRepository dependencies = new JdbcDependencyRepository(dataSource);
        TaskService service = new TaskService(
                tasks,
                dependencies,
                new JdbcLayoutRepository(dataSource),
                new JdbcTransaction(dataSource)
        );

        Task a = service.createTask("A", "", new TaskTag("Работа", "#3B82F6"), 1, LocalDateTime.now().plusDays(1));
        Task b = service.createTask("B", "", new TaskTag("Работа", "#3B82F6"), 1, LocalDateTime.now().plusDays(1));
        service.addDependency(a.getId(), b.getId());

        assertThrows(ValidationException.class, () -> service.addDependency(b.getId(), a.getId()));
        assertEquals(List.of(b.getId()), dependencies.findSuccessors(a.getId()));
        assertEquals(1, dependencies.findAll().size());
    }

    @Test
    void manualArrowRoutesRoundTripReplaceAndCleanup() {
        taskRepository.save(task(1001L, "A"));
        taskRepository.save(task(1002L, "B"));
        taskRepository.save(task(1003L, "C"));
        String kind = ArrowRouteRepository.KIND_DEPENDENCY;
        layoutRepository.replaceArrowRoute(kind, 1001L, 1001L, 1002L,
                List.of(new ArrowRoutePoint(30.0, 40.0), new ArrowRoutePoint(30.0, 120.0)));
        layoutRepository.replaceArrowRoute(kind, 1001L, 1001L, 1003L,
                List.of(new ArrowRoutePoint(-25.0, 50.0)));
        assertEquals(3, layoutRepository.findAllArrowRoutes().size());

        layoutRepository.replaceArrowRoute(kind, 1001L, 1001L, 1002L,
                List.of(new ArrowRoutePoint(45.0, 90.0)));
        List<app.model.ArrowRoute> all = layoutRepository.findAllArrowRoutes();
        assertEquals(2, all.size());
        assertTrue(all.stream().anyMatch(route -> route.fromTaskId() == 1001L
                && route.toTaskId() == 1002L && route.dx() == 45.0 && route.dy() == 90.0));

        layoutRepository.deleteArrowRoutesForLink(kind, 1001L, 1002L);
        assertEquals(1, layoutRepository.findAllArrowRoutes().size());
        assertTrue(layoutRepository.findAllArrowRoutes().stream()
                .allMatch(route -> route.toTaskId() == 1003L));

        layoutRepository.deleteArrowRoutesForTask(1003L);
        assertTrue(layoutRepository.findAllArrowRoutes().isEmpty());

        layoutRepository.replaceArrowRoute(ArrowRouteRepository.KIND_ENTRY, 1001L, 1001L, 1002L,
                List.of(new ArrowRoutePoint(10.0, 20.0)));
        layoutRepository.clearArrowRoutes();
        assertTrue(layoutRepository.findAllArrowRoutes().isEmpty());
    }

    @Test
    void treeRepositorySeedsMainAndPersistsAdditionalTrees() {
        TaskTree main = treeRepository.findMain().orElseThrow();
        assertEquals("НАЧАЛО", main.name());
        assertTrue(main.main());
        assertEquals(1, treeRepository.findAll().size());

        TaskTree saved = new TaskTree(5001L, "Здоровье", false, 100.0, 200.0);
        treeRepository.save(saved);
        assertEquals(saved, treeRepository.findById(5001L).orElseThrow());
        assertEquals(2, treeRepository.findAll().size());

        treeRepository.save(saved.withPosition(300.0, 400.0));
        assertEquals(300.0, treeRepository.findById(5001L).orElseThrow().x(), 0.001);
        assertEquals(400.0, treeRepository.findById(5001L).orElseThrow().y(), 0.001);

        treeRepository.deleteById(5001L);
        assertTrue(treeRepository.findById(5001L).isEmpty());
        assertTrue(treeRepository.findMain().isPresent());
    }

    @Test
    void taskServiceCreatesTreesMergesIntoMainAndProtectsMain() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("trees.db").toAbsolutePath());
        new DatabaseMigrator(dataSource).migrate();
        JdbcLayoutRepository treeLayout = new JdbcLayoutRepository(dataSource);
        TaskService service = new TaskService(
                new JdbcTaskRepository(dataSource),
                new JdbcDependencyRepository(dataSource),
                treeLayout,
                new JdbcTreeRepository(dataSource),
                new JdbcTransaction(dataSource)
        );
        TaskTag tag = new TaskTag("Работа", "#3B82F6");
        assertTrue(service.supportsTrees());

        TaskTree main = service.ensureMainTree();
        TaskTree health = service.createTree("Здоровье");
        assertTrue(service.findMainTree().isPresent());
        assertEquals(2, service.findAllTrees().size());
        assertThrows(ValidationException.class, () -> service.createTree("  "));
        assertThrows(ValidationException.class, () -> service.createTree("начАло"));
        assertThrows(ValidationException.class, () -> service.createTree("Здоровье"));

        Task life = service.createTask("Жизнь", "", tag, 5, null);
        Task run = service.createTask("Бег", "", tag, 4, null, null, health.id());
        Task stretch = service.createTask("Растяжка", "", tag, 2, null, run.getId());
        assertEquals(main.id(), life.getTreeId());
        assertEquals(health.id(), run.getTreeId());
        assertEquals(health.id(), stretch.getTreeId());
        assertEquals(2, service.findTreeTasks(health.id()).size());
        assertThrows(ValidationException.class,
                () -> service.createTask("Чужая", "", tag, 1, null, run.getId(), main.id()));
        assertThrows(ValidationException.class,
                () -> service.createTask("Без дерева", "", tag, 1, null, null, 987654321L));

        service.mergeIntoMain(health.id());
        assertTrue(service.findTree(health.id()).isEmpty());
        assertEquals(1, service.findAllTrees().size());
        assertEquals(3, service.findTreeTasks(main.id()).size());
        assertEquals(main.id(), service.findById(run.getId()).orElseThrow().getTreeId());
        assertEquals(main.id(), service.findById(stretch.getId()).orElseThrow().getTreeId());

        assertThrows(ValidationException.class, () -> service.deleteTree(main.id()));
        assertThrows(ValidationException.class, () -> service.mergeIntoMain(main.id()));
        assertThrows(ValidationException.class, () -> service.mergeTree(main.id(), main.id()));
        assertTrue(service.findTree(main.id()).isPresent());

        TaskTree work = service.createTree("Работа");
        Task report = service.createTask("Отчёт", "", tag, 3, null, null, work.id());
        treeLayout.savePosition(report.getId(), 10.0, 20.0);
        service.deleteTree(work.id());
        assertTrue(service.findById(report.getId()).isEmpty());
        assertTrue(treeLayout.findPosition(report.getId()).isEmpty());
        assertTrue(service.findTree(work.id()).isEmpty());
        assertTrue(service.findById(life.getId()).isPresent());
    }

    private static Task task(long id, String name) {
        return new Task(
                id,
                name,
                "Описание",
                new TaskTag("Работа", "#3B82F6"),
                TaskStatus.TODO,
                5,
                LocalDateTime.of(2026, 2, 1, 10, 0),
                LocalDateTime.of(2026, 1, 1, 10, 0)
        );
    }
}
