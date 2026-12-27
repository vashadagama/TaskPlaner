package app.service;

import app.exception.ValidationException;
import app.model.DependencyKind;
import app.model.Task;
import app.model.TaskDependency;
import app.model.TaskPosition;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.repository.DependencyRepository;
import app.repository.LayoutRepository;
import app.repository.TaskRepository;
import app.repository.TransactionRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskServiceTest {

    private static final TaskTag TAG = new TaskTag("Работа", "#3B82F6");
    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 1, 1, 10, 0);

    private InMemoryTaskRepository taskRepository;
    private InMemoryDependencyRepository dependencyRepository;
    private InMemoryLayoutRepository layoutRepository;
    private RecordingTransactionRunner transactionRunner;
    private TaskService taskService;

    @BeforeEach
    void setUp() {
        taskRepository = new InMemoryTaskRepository();
        dependencyRepository = new InMemoryDependencyRepository();
        layoutRepository = new InMemoryLayoutRepository();
        transactionRunner = new RecordingTransactionRunner();
        taskService = new TaskService(taskRepository, dependencyRepository, layoutRepository, transactionRunner);
    }

    @Test
    void createTaskWithValidDataSavesTask() {
        Task created = taskService.createTask("Проверить сборку", "Описание", TAG, 5, null);

        assertNotNull(created.getId());
        assertEquals(1, taskRepository.saveCalls);
        assertEquals(Optional.of(created), taskRepository.findById(created.getId()));
        assertEquals(TaskStatus.TODO, created.getStatus());
    }

    @Test
    void createTaskWithBlankNameThrowsAndDoesNotSave() {
        assertThrows(ValidationException.class,
                () -> taskService.createTask("   ", "", TAG, 5, null));

        assertEquals(0, taskRepository.saveCalls);
        assertTrue(taskRepository.findAll().isEmpty());
    }

    @Test
    void changeStatusOnMissingTaskThrows() {
        assertThrows(ValidationException.class,
                () -> taskService.changeStatus(999L, TaskStatus.DONE));
        assertTrue(taskRepository.findAll().isEmpty());
    }

    @Test
    void blockedTaskCannotStartButCanAfterPredecessorIsDone() {
        saveTask(1L, "A", TaskStatus.TODO);
        saveTask(2L, "B", TaskStatus.TODO);
        taskService.addDependency(1L, 2L);

        assertTrue(assertThrows(ValidationException.class,
                () -> taskService.changeStatus(2L, TaskStatus.IN_PROGRESS))
                .getMessage().contains("заблокирована"));

        assertEquals(TaskStatus.TODO, taskRepository.findById(2L).orElseThrow().getStatus());

        taskService.changeStatus(1L, TaskStatus.DONE);
        Task started = taskService.changeStatus(2L, TaskStatus.IN_PROGRESS);

        assertEquals(TaskStatus.IN_PROGRESS, started.getStatus());
        assertEquals(TaskStatus.IN_PROGRESS, taskRepository.findById(2L).orElseThrow().getStatus());
    }

    @Test
    void updateTaskCannotBypassStatusInvariants() {
        saveTask(1L, "A", TaskStatus.TODO);
        saveTask(2L, "B", TaskStatus.TODO);
        taskService.addDependency(1L, 2L);
        Task b = taskRepository.findById(2L).orElseThrow();

        b.setStatus(TaskStatus.IN_PROGRESS);
        assertThrows(ValidationException.class, () -> taskService.updateTask(b));
        assertEquals(TaskStatus.TODO, taskRepository.findById(2L).orElseThrow().getStatus());

        b.setStatus(TaskStatus.DONE);
        assertThrows(ValidationException.class, () -> taskService.updateTask(b));
        assertEquals(TaskStatus.TODO, taskRepository.findById(2L).orElseThrow().getStatus());
    }

    @Test
    void deleteTaskCleansDependenciesLayoutAndTaskInSingleTransaction() {
        saveTask(1L, "A", TaskStatus.TODO);
        saveTask(2L, "B", TaskStatus.TODO);
        taskService.addDependency(1L, 2L);
        layoutRepository.savePosition(1L, 10.0, 20.0);
        layoutRepository.savePosition(2L, 30.0, 40.0);

        transactionRunner.transactionCalls = 0;
        dependencyRepository.removeAllCalls = 0;
        taskRepository.deleteCalls = 0;

        taskService.deleteTask(2L);

        assertEquals(1, transactionRunner.transactionCalls);
        assertEquals(1, dependencyRepository.removeAllCalls);
        assertEquals(List.of(2L), dependencyRepository.removedAllForTasks);
        assertEquals(List.of(2L), layoutRepository.deletedIds);
        assertEquals(1, taskRepository.deleteCalls);
        assertTrue(taskRepository.findById(2L).isEmpty());
        assertTrue(taskRepository.findById(1L).isPresent());
        assertTrue(dependencyRepository.findAll().isEmpty());
        assertTrue(dependencyRepository.findSuccessors(1L).isEmpty());
        assertTrue(layoutRepository.findPosition(2L).isEmpty());
        assertEquals(Optional.of(new TaskPosition(1L, 10.0, 20.0)), layoutRepository.findPosition(1L));
    }

    @Test
    void deleteMissingTaskThrowsWithoutDeletingData() {
        saveTask(1L, "A", TaskStatus.TODO);
        taskRepository.deleteCalls = 0;

        assertThrows(ValidationException.class, () -> taskService.deleteTask(999L));

        assertEquals(0, taskRepository.deleteCalls);
        assertTrue(taskRepository.findById(1L).isPresent());
    }

    @Test
    void addDependencyRejectsSelfCycleAndMissingTask() {
        saveTask(1L, "A", TaskStatus.TODO);
        saveTask(2L, "B", TaskStatus.TODO);
        taskService.addDependency(1L, 2L);

        assertThrows(ValidationException.class, () -> taskService.addDependency(1L, 1L));
        assertThrows(ValidationException.class, () -> taskService.addDependency(2L, 1L));
        assertThrows(ValidationException.class, () -> taskService.addDependency(1L, 999L));

        assertEquals(List.of(new TaskDependency(1L, 2L)), dependencyRepository.findAll());
    }

    @Test
    void changeDependencyTargetSwapsEdgeAndRejectsInvalidTargets() {
        saveTask(1L, "A", TaskStatus.TODO);
        saveTask(2L, "B", TaskStatus.TODO);
        saveTask(3L, "C", TaskStatus.TODO);
        saveTask(4L, "D", TaskStatus.TODO);
        taskService.addDependency(1L, 2L);

        taskService.changeDependencyTarget(1L, 2L, 3L);
        assertEquals(List.of(new TaskDependency(1L, 3L)), dependencyRepository.findAll());

        assertThrows(ValidationException.class, () -> taskService.changeDependencyTarget(1L, 2L, 4L));
        assertThrows(ValidationException.class, () -> taskService.changeDependencyTarget(1L, 3L, 1L));
        assertEquals(List.of(new TaskDependency(1L, 3L)), dependencyRepository.findAll());

        taskService.addDependency(1L, 4L);
        assertThrows(ValidationException.class, () -> taskService.changeDependencyTarget(1L, 3L, 4L));
        assertEquals(List.of(new TaskDependency(1L, 3L), new TaskDependency(1L, 4L)),
                dependencyRepository.findAll());

        taskService.addDependency(2L, 1L);
        assertThrows(ValidationException.class, () -> taskService.changeDependencyTarget(1L, 3L, 2L));
        assertEquals(List.of(new TaskDependency(1L, 3L), new TaskDependency(1L, 4L),
                        new TaskDependency(2L, 1L)),
                dependencyRepository.findAll());
        assertThrows(ValidationException.class, () -> taskService.changeDependencyTarget(1L, 3L, 999L));

        saveTask(5L, "Готово", TaskStatus.DONE);
        assertThrows(ValidationException.class, () -> taskService.changeDependencyTarget(1L, 3L, 5L));
        assertEquals(List.of(new TaskDependency(1L, 3L), new TaskDependency(1L, 4L),
                        new TaskDependency(2L, 1L)),
                dependencyRepository.findAll());
    }

    @Test
    void changeDependencyTargetPreservesOptionalKind() {
        saveTask(1L, "A", TaskStatus.TODO);
        saveTask(2L, "B", TaskStatus.TODO);
        saveTask(3L, "C", TaskStatus.TODO);
        taskService.addOptionalDependency(1L, 2L);

        taskService.changeDependencyTarget(1L, 2L, 3L);

        assertEquals(List.of(new TaskDependency(1L, 3L, DependencyKind.OPTIONAL)),
                dependencyRepository.findAll());
        assertTrue(dependencyRepository.find(1L, 3L).orElseThrow().optional());
    }

    @Test
    void changeDependencyTargetPreservesAlternativeKind() {
        saveTask(1L, "A", TaskStatus.TODO);
        saveTask(2L, "B", TaskStatus.TODO);
        saveTask(3L, "C", TaskStatus.TODO);
        taskService.addAlternativeDependency(1L, 2L);

        taskService.changeDependencyTarget(1L, 2L, 3L);

        assertEquals(List.of(new TaskDependency(1L, 3L, DependencyKind.ALTERNATIVE)),
                dependencyRepository.findAll());
        assertTrue(dependencyRepository.find(1L, 3L).orElseThrow().alternative());
    }

    @Test
    void alternativeKindCannotBeIntroducedForStartedTargetBeforeSourceIsDone() {
        saveTask(10L, "X", TaskStatus.TODO);
        saveTask(11L, "Y", TaskStatus.TODO);
        taskService.addOptionalDependency(10L, 11L);
        taskService.changeStatus(11L, TaskStatus.IN_PROGRESS);

        ValidationException error = assertThrows(ValidationException.class,
                () -> taskService.setDependencyKind(10L, 11L, DependencyKind.ALTERNATIVE));
        assertTrue(error.getMessage().contains("уже начата или выполнена"));
        assertTrue(dependencyRepository.find(10L, 11L).orElseThrow().optional());

        taskService.changeStatus(10L, TaskStatus.DONE);
        taskService.setDependencyKind(10L, 11L, DependencyKind.ALTERNATIVE);
        assertTrue(dependencyRepository.find(10L, 11L).orElseThrow().alternative());
        taskService.changeStatus(11L, TaskStatus.DONE);
        assertEquals(TaskStatus.DONE, taskRepository.findById(11L).orElseThrow().getStatus());
    }

    @Test
    void createSubtaskStoresParentAndRejectsMissingParent() {
        Task parent = taskService.createTask("Родитель", "", TAG, 5, null);
        Task child = taskService.createTask("Подзадача", "", TAG, 3, null, parent.getId());

        assertEquals(parent.getId(), child.getParentId());
        assertEquals(List.of(child.getId()),
                taskService.findChildren(parent.getId()).stream().map(Task::getId).toList());
        assertThrows(ValidationException.class,
                () -> taskService.createTask("Сирота", "", TAG, 1, null, 99999L));
        assertEquals(2, taskRepository.findAll().size());
    }

    @Test
    void setParentRejectsSelfAndCyclesAndAllowsDetaching() {
        saveTask(1L, "A", TaskStatus.TODO);
        saveTask(2L, "B", TaskStatus.TODO, 1L);
        saveTask(3L, "C", TaskStatus.TODO, 2L);
        saveTask(4L, "D", TaskStatus.TODO);

        assertEquals(List.of(1L, 2L, 3L), taskService.findSubtreeIds(1L));
        assertThrows(ValidationException.class, () -> taskService.setParent(1L, 1L));
        assertThrows(ValidationException.class, () -> taskService.setParent(1L, 2L));
        assertThrows(ValidationException.class, () -> taskService.setParent(1L, 3L));
        assertThrows(ValidationException.class, () -> taskService.setParent(1L, 999L));
        assertEquals(null, taskRepository.findById(1L).orElseThrow().getParentId());

        taskService.setParent(4L, 2L);
        assertEquals(2L, taskRepository.findById(4L).orElseThrow().getParentId());
        assertEquals(List.of(2L, 3L, 4L), taskService.findSubtreeIds(2L));

        taskService.setParent(3L, null);
        assertEquals(null, taskRepository.findById(3L).orElseThrow().getParentId());
        assertEquals(List.of(1L, 2L, 4L), taskService.findSubtreeIds(1L));
    }

    @Test
    void createTaskAllowsTenLevelsAndRejectsEleventh() {
        Task current = taskService.createTask("Уровень 1", "", TAG, 1, null);
        assertEquals(1, taskService.depthOf(current.getId()));
        for (int level = 2; level <= TaskService.MAX_DEPTH; level++) {
            current = taskService.createTask("Уровень " + level, "", TAG, 1, null, current.getId());
            assertEquals(level, taskService.depthOf(current.getId()));
        }
        long deepestId = current.getId();
        ValidationException error = assertThrows(ValidationException.class,
                () -> taskService.createTask("Уровень 11", "", TAG, 1, null, deepestId));
        assertTrue(error.getMessage().contains("10"));
        assertEquals(TaskService.MAX_DEPTH, taskRepository.findAll().size());
    }

    @Test
    void setParentRejectsMovingSubtreeBeyondMaxDepth() {
        Task root = taskService.createTask("Уровень 1", "", TAG, 1, null);
        Task current = root;
        long levelNineId = root.getId();
        long deepestId = root.getId();
        for (int level = 2; level <= TaskService.MAX_DEPTH; level++) {
            current = taskService.createTask("Уровень " + level, "", TAG, 1, null, current.getId());
            if (level == TaskService.MAX_DEPTH - 1) {
                levelNineId = current.getId();
            }
            deepestId = current.getId();
        }
        Task branchRoot = taskService.createTask("Ветка", "", TAG, 1, null);
        Task branchChild = taskService.createTask("Лист ветки", "", TAG, 1, null, branchRoot.getId());

        long targetNine = levelNineId;
        long targetTen = deepestId;
        assertThrows(ValidationException.class, () -> taskService.setParent(branchRoot.getId(), targetNine));
        assertThrows(ValidationException.class, () -> taskService.setParent(branchChild.getId(), targetTen));
        assertEquals(null, taskRepository.findById(branchRoot.getId()).orElseThrow().getParentId());
        assertEquals(branchRoot.getId(),
                taskRepository.findById(branchChild.getId()).orElseThrow().getParentId());

        taskService.setParent(branchChild.getId(), levelNineId);
        assertEquals(levelNineId,
                taskRepository.findById(branchChild.getId()).orElseThrow().getParentId());
        assertEquals(TaskService.MAX_DEPTH, taskService.depthOf(branchChild.getId()));
    }

    @Test
    void deleteTaskRemovesEntireSubtreeWithDependenciesAndPositions() {
        saveTask(1L, "Parent", TaskStatus.TODO);
        saveTask(2L, "Child", TaskStatus.TODO, 1L);
        saveTask(3L, "Grandchild", TaskStatus.TODO, 2L);
        saveTask(4L, "Other", TaskStatus.TODO);
        taskService.addDependency(1L, 2L);
        taskService.addDependency(2L, 3L);
        taskService.addDependency(4L, 1L);
        layoutRepository.savePosition(1L, 10.0, 20.0);
        layoutRepository.savePosition(2L, 30.0, 40.0);
        layoutRepository.savePosition(3L, 50.0, 60.0);
        layoutRepository.savePosition(4L, 70.0, 80.0);

        transactionRunner.transactionCalls = 0;
        taskRepository.deleteCalls = 0;
        taskService.deleteTask(1L);

        assertEquals(1, transactionRunner.transactionCalls);
        assertEquals(3, taskRepository.deleteCalls);
        assertTrue(taskRepository.findById(1L).isEmpty());
        assertTrue(taskRepository.findById(2L).isEmpty());
        assertTrue(taskRepository.findById(3L).isEmpty());
        assertTrue(taskRepository.findById(4L).isPresent());
        assertTrue(dependencyRepository.findAll().isEmpty());
        assertEquals(Optional.of(new TaskPosition(4L, 70.0, 80.0)), layoutRepository.findPosition(4L));
        assertEquals(3, layoutRepository.deletedIds.size());
    }

    private void saveTask(long id, String name, TaskStatus status) {
        saveTask(id, name, status, null);
    }

    private void saveTask(long id, String name, TaskStatus status, Long parentId) {
        taskRepository.save(new Task(id, name, "", TAG, status, 0, null, UPDATED, parentId));
    }

    private static class InMemoryTaskRepository implements TaskRepository {
        private final Map<Long, Task> tasks = new LinkedHashMap<>();
        private int saveCalls;
        private int deleteCalls;

        @Override
        public void save(Task task) {
            saveCalls++;
            tasks.put(task.getId(), copy(task));
        }

        @Override
        public Optional<Task> findById(Long id) {
            Task task = tasks.get(id);
            return Optional.ofNullable(task == null ? null : copy(task));
        }

        @Override
        public List<Task> findAll() {
            return tasks.values().stream().map(InMemoryTaskRepository::copy).toList();
        }

        @Override
        public void deleteById(Long id) {
            deleteCalls++;
            tasks.remove(id);
        }

        private static Task copy(Task task) {
            return new Task(
                    task.getId(),
                    task.getName(),
                    task.getDescription(),
                    task.getTag(),
                    task.getStatus(),
                    task.getPriority(),
                    task.getTargetTime(),
                    task.getUpdatedAt(),
                    task.getParentId(),
                    task.getTreeId()
            );
        }
    }

    private static class InMemoryDependencyRepository implements DependencyRepository {
        private final Set<TaskDependency> edges = new LinkedHashSet<>();
        private final List<Long> removedAllForTasks = new ArrayList<>();
        private int removeAllCalls;

        @Override
        public void add(long fromId, long toId, app.model.DependencyKind kind) {
            edges.add(new TaskDependency(fromId, toId, kind));
        }

        @Override
        public void updateKind(long fromId, long toId, app.model.DependencyKind kind) {
            Optional<TaskDependency> existing = edges.stream()
                    .filter(edge -> edge.fromId() == fromId && edge.toId() == toId)
                    .findFirst();
            if (existing.isPresent()) {
                edges.remove(existing.get());
                edges.add(new TaskDependency(fromId, toId, kind));
            }
        }

        @Override
        public void remove(long fromId, long toId) {
            edges.removeIf(edge -> edge.fromId() == fromId && edge.toId() == toId);
        }

        @Override
        public void removeAllForTask(long taskId) {
            removeAllCalls++;
            removedAllForTasks.add(taskId);
            edges.removeIf(edge -> edge.fromId() == taskId || edge.toId() == taskId);
        }

        @Override
        public List<TaskDependency> findAll() {
            return new ArrayList<>(edges);
        }

        @Override
        public List<Long> findPredecessors(long taskId) {
            return edges.stream()
                    .filter(edge -> edge.toId() == taskId)
                    .map(TaskDependency::fromId)
                    .sorted()
                    .collect(Collectors.toList());
        }

        @Override
        public List<Long> findSuccessors(long taskId) {
            return edges.stream()
                    .filter(edge -> edge.fromId() == taskId)
                    .map(TaskDependency::toId)
                    .sorted()
                    .collect(Collectors.toList());
        }

        @Override
        public List<Long> findRequiredPredecessors(long taskId) {
            return edges.stream()
                    .filter(edge -> edge.toId() == taskId && edge.required())
                    .map(TaskDependency::fromId)
                    .sorted()
                    .collect(Collectors.toList());
        }

        @Override
        public List<Long> findRequiredSuccessors(long taskId) {
            return edges.stream()
                    .filter(edge -> edge.fromId() == taskId && edge.required())
                    .map(TaskDependency::toId)
                    .sorted()
                    .collect(Collectors.toList());
        }
    }

    private static class InMemoryLayoutRepository implements LayoutRepository {
        private final Map<Long, TaskPosition> positions = new LinkedHashMap<>();
        private final List<Long> deletedIds = new ArrayList<>();

        @Override
        public void savePosition(long taskId, double x, double y) {
            positions.put(taskId, new TaskPosition(taskId, x, y));
        }

        @Override
        public Optional<TaskPosition> findPosition(long taskId) {
            return Optional.ofNullable(positions.get(taskId));
        }

        @Override
        public List<TaskPosition> findAll() {
            return new ArrayList<>(positions.values());
        }

        @Override
        public void deletePosition(long taskId) {
            deletedIds.add(taskId);
            positions.remove(taskId);
        }
    }

    private static class RecordingTransactionRunner implements TransactionRunner {
        private int transactionCalls;

        @Override
        public <T> T execute(Supplier<T> action) {
            transactionCalls++;
            return action.get();
        }
    }
}
