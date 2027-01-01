package app.service;

import app.exception.ValidationException;
import app.model.DependencyKind;
import app.model.Task;
import app.model.TaskDependency;
import app.model.TaskEntry;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.repository.DependencyRepository;
import app.repository.EntryRepository;
import app.repository.ExitRepository;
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
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphServiceTest {

    private static final TaskTag TAG = new TaskTag("Работа", "#3B82F6");
    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 1, 1, 10, 0);

    private InMemoryTaskRepository taskRepository;
    private InMemoryDependencyRepository dependencyRepository;
    private InMemoryExitRepository exitRepository;
    private InMemoryEntryRepository entryRepository;
    private GraphService graphService;
    private TaskService taskService;

    @BeforeEach
    void setUp() {
        taskRepository = new InMemoryTaskRepository();
        dependencyRepository = new InMemoryDependencyRepository();
        exitRepository = new InMemoryExitRepository();
        entryRepository = new InMemoryEntryRepository();
        graphService = new GraphService(taskRepository, dependencyRepository);
        taskService = new TaskService(
                taskRepository,
                dependencyRepository,
                null,
                null,
                exitRepository,
                entryRepository,
                TransactionRunner.direct()
        );
    }

    @Test
    void rejectsTwoNodeCycle() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        taskService.addDependency(1, 2);

        assertTrue(graphService.wouldCreateCycle(2, 1));
        assertThrows(ValidationException.class, () -> taskService.addDependency(2, 1));
        assertEquals(1, dependencyRepository.findAll().size());
    }

    @Test
    void rejectsThreeNodeCycle() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        addTask(3, "C", 0, null);
        taskService.addDependency(1, 2);
        taskService.addDependency(2, 3);

        assertTrue(graphService.wouldCreateCycle(3, 1));
        assertThrows(ValidationException.class, () -> taskService.addDependency(3, 1));
        assertEquals(2, dependencyRepository.findAll().size());
    }

    @Test
    void readyAndBlockedAreCalculatedForDiamondGraph() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        addTask(3, "C", 0, null);
        addTask(4, "D", 0, null);
        taskService.addDependency(1, 2);
        taskService.addDependency(1, 3);
        taskService.addDependency(2, 4);
        taskService.addDependency(3, 4);

        assertEquals(List.of(1L), ids(graphService.getReadyTasks()));
        assertTrue(ids(graphService.getBlockedTasks()).contains(4L));

        taskService.changeStatus(1, TaskStatus.DONE);
        assertEquals(List.of(2L, 3L), ids(graphService.getReadyTasks()));
        assertTrue(ids(graphService.getBlockedTasks()).contains(4L));

        taskService.changeStatus(2, TaskStatus.DONE);
        assertFalse(ids(graphService.getReadyTasks()).contains(4L));
        assertTrue(ids(graphService.getBlockedTasks()).contains(4L));

        taskService.changeStatus(3, TaskStatus.DONE);
        assertEquals(List.of(4L), ids(graphService.getReadyTasks()));
        assertFalse(ids(graphService.getBlockedTasks()).contains(4L));
    }

    @Test
    void removingDependencyFreesTask() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        taskService.addDependency(1, 2);

        assertFalse(ids(graphService.getReadyTasks()).contains(2L));
        assertTrue(ids(graphService.getBlockedTasks()).contains(2L));

        taskService.removeDependency(1, 2);

        assertTrue(ids(graphService.getReadyTasks()).contains(2L));
        assertFalse(ids(graphService.getBlockedTasks()).contains(2L));
    }

    @Test
    void topologicalOrderOnChainReturnsIdsInOrder() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        addTask(3, "C", 0, null);
        taskService.addDependency(1, 2);
        taskService.addDependency(2, 3);

        assertEquals(List.of(1L, 2L, 3L), graphService.topologicalOrder());
    }

    @Test
    void topologicalOrderThrowsOnCycle() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        dependencyRepository.add(1, 2);
        dependencyRepository.add(2, 1);

        assertThrows(ValidationException.class, () -> graphService.topologicalOrder());
    }

    @Test
    void readyTasksAreSortedByPriorityTargetTimeAndId() {
        LocalDateTime day1 = LocalDateTime.of(2026, 2, 1, 10, 0);
        LocalDateTime day2 = LocalDateTime.of(2026, 2, 2, 10, 0);
        LocalDateTime day3 = LocalDateTime.of(2026, 2, 3, 10, 0);

        addTask(10, "priority 5 day2", 5, day2);
        addTask(11, "priority 10 day3", 10, day3);
        addTask(12, "priority 5 no target", 5, null);
        addTask(13, "priority 5 day1", 5, day1);
        addTask(14, "priority 5 day1 lower id", 5, day1);

        assertEquals(List.of(11L, 13L, 14L, 10L, 12L), ids(graphService.getReadyTasks()));
    }

    @Test
    void completingChainRequiresPredecessorsInOrder() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        addTask(3, "C", 0, null);
        taskService.addDependency(1, 2);
        taskService.addDependency(2, 3);

        ValidationException blockedB = assertThrows(ValidationException.class,
                () -> taskService.changeStatus(2, TaskStatus.DONE));
        assertTrue(blockedB.getMessage().contains("1"));
        assertEquals(TaskStatus.TODO, taskRepository.findById(2L).orElseThrow().getStatus());

        assertThrows(ValidationException.class, () -> taskService.changeStatus(3, TaskStatus.DONE));

        taskService.changeStatus(1, TaskStatus.DONE);
        assertThrows(ValidationException.class, () -> taskService.changeStatus(3, TaskStatus.DONE));

        taskService.changeStatus(2, TaskStatus.DONE);
        taskService.changeStatus(3, TaskStatus.DONE);

        assertEquals(TaskStatus.DONE, taskRepository.findById(1L).orElseThrow().getStatus());
        assertEquals(TaskStatus.DONE, taskRepository.findById(2L).orElseThrow().getStatus());
        assertEquals(TaskStatus.DONE, taskRepository.findById(3L).orElseThrow().getStatus());
    }

    @Test
    void revertingDoneTaskRequiresRevertingDependentsFirst() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        taskService.addDependency(1, 2);
        taskService.changeStatus(1, TaskStatus.DONE);
        taskService.changeStatus(2, TaskStatus.DONE);

        ValidationException e = assertThrows(ValidationException.class,
                () -> taskService.changeStatus(1, TaskStatus.TODO));
        assertTrue(e.getMessage().contains("2"));
        assertEquals(TaskStatus.DONE, taskRepository.findById(1L).orElseThrow().getStatus());

        assertThrows(ValidationException.class, () -> taskService.changeStatus(1, TaskStatus.IN_PROGRESS));

        taskService.changeStatus(2, TaskStatus.TODO);
        taskService.changeStatus(1, TaskStatus.TODO);
        assertEquals(TaskStatus.TODO, taskRepository.findById(1L).orElseThrow().getStatus());
    }

    @Test
    void dependencyCannotMakeDoneTaskDependOnIncompleteTask() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        taskService.changeStatus(2, TaskStatus.DONE);

        ValidationException e = assertThrows(ValidationException.class,
                () -> taskService.addDependency(1, 2));
        assertTrue(e.getMessage().contains("уже выполнена"));
        assertTrue(dependencyRepository.findAll().isEmpty());

        taskService.changeStatus(1, TaskStatus.DONE);
        taskService.addDependency(1, 2);
        assertEquals(List.of(new TaskDependency(1L, 2L)), dependencyRepository.findAll());
    }

    @Test
    void graphQueryHelpersExposePredecessorsSuccessorsAndBlockedState() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        taskService.addDependency(1, 2);

        assertEquals(List.of(1L), graphService.getPredecessors(2L));
        assertEquals(List.of(2L), graphService.getSuccessors(1L));
        assertTrue(graphService.isBlocked(2L));
        assertFalse(graphService.isBlocked(1L));

        taskService.changeStatus(1, TaskStatus.DONE);
        assertFalse(graphService.isBlocked(2L));
    }

    @Test
    void optionalDependencyDoesNotBlockButStillPreventsCycles() {
        addTask(1, "Обязательный путь", 0, null);
        addTask(2, "Необязательный помощник", 0, null);
        addTask(3, "Цель", 0, null);
        taskService.addDependency(1, 3);
        taskService.addOptionalDependency(2, 3);

        // Пока обязательный предшественник не выполнен, цель заблокирована.
        assertFalse(ids(graphService.getReadyTasks()).contains(3L));
        assertTrue(graphService.isBlocked(3L));

        // Необязательный помощник ещё TODO, но после обязательного путь открыт.
        taskService.changeStatus(1, TaskStatus.DONE);
        assertTrue(ids(graphService.getReadyTasks()).contains(2L));
        assertTrue(ids(graphService.getReadyTasks()).contains(3L));
        assertFalse(graphService.isBlocked(3L));
        assertEquals(List.of(1L, 2L), dependencyRepository.findPredecessors(3L));
        assertEquals(List.of(1L), dependencyRepository.findRequiredPredecessors(3L));

        // Необязательная связь всё равно участвует в топологии и запрещает цикл.
        ValidationException cycle = assertThrows(ValidationException.class,
                () -> taskService.addOptionalDependency(3, 1));
        assertTrue(cycle.getMessage().contains("цикл"));
        assertEquals(2, dependencyRepository.findAll().size());
    }

    @Test
    void optionalDependentsDoNotBlockRevertingCompletedTask() {
        addTask(1, "Обязательный источник", 0, null);
        addTask(2, "Необязательный зависимый", 0, null);
        taskService.addOptionalDependency(1, 2);
        taskService.changeStatus(1, TaskStatus.DONE);
        taskService.changeStatus(2, TaskStatus.DONE);

        // Зависимый выполнен, но связь необязательная — вернуть источник можно.
        taskService.changeStatus(1, TaskStatus.TODO);
        assertEquals(TaskStatus.TODO, taskRepository.findById(1L).orElseThrow().getStatus());

        // После превращения в обязательную связь инвариант снова защищает DONE-цель.
        taskService.changeStatus(1, TaskStatus.DONE);
        taskService.setDependencyKind(1, 2, app.model.DependencyKind.REQUIRED);
        ValidationException revert = assertThrows(ValidationException.class,
                () -> taskService.changeStatus(1, TaskStatus.TODO));
        assertTrue(revert.getMessage().contains("2"));
        assertEquals(TaskStatus.DONE, taskRepository.findById(1L).orElseThrow().getStatus());
    }

    @Test
    void convertingOptionalToRequiredChecksTargetStatus() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        taskService.addOptionalDependency(1, 2);
        taskService.changeStatus(2, TaskStatus.IN_PROGRESS);

        ValidationException e = assertThrows(ValidationException.class,
                () -> taskService.setDependencyKind(1, 2, app.model.DependencyKind.REQUIRED));
        assertTrue(e.getMessage().contains("уже начата или выполнена"));
        assertTrue(dependencyRepository.find(1, 2).orElseThrow().optional());

        // Обратное превращение в необязательную разрешено всегда.
        taskService.changeStatus(2, TaskStatus.DONE);
        taskService.changeStatus(1, TaskStatus.DONE);
        taskService.setDependencyKind(1, 2, app.model.DependencyKind.REQUIRED);
        taskService.setDependencyKind(1, 2, app.model.DependencyKind.OPTIONAL);
        assertTrue(dependencyRepository.find(1, 2).orElseThrow().optional());

        assertThrows(ValidationException.class,
                () -> taskService.setDependencyKind(2, 1, app.model.DependencyKind.OPTIONAL));
    }

    @Test
    void duplicateAndMissingDependenciesAreRejected() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        taskService.addDependency(1, 2);

        ValidationException duplicate = assertThrows(ValidationException.class,
                () -> taskService.addDependency(1, 2));
        assertTrue(duplicate.getMessage().contains("уже существует"));

        ValidationException missing = assertThrows(ValidationException.class,
                () -> taskService.removeDependency(2, 1));
        assertTrue(missing.getMessage().contains("не найдена"));

        assertEquals(List.of(new TaskDependency(1L, 2L)), dependencyRepository.findAll());
    }
    @Test
    void alternativeDependenciesRequireAtLeastOnePredecessor() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        addTask(3, "Цель", 0, null);
        taskService.addAlternativeDependency(1, 3);
        taskService.addAlternativeDependency(2, 3);

        assertFalse(ids(graphService.getReadyTasks()).contains(3L));
        assertTrue(graphService.isBlocked(3L));
        assertEquals(List.of(1L, 2L), graphService.findIncompletePredecessors(3L));
        assertTrue(graphService.describeIncompletePredecessors(3L).contains("альтернативных"));

        // Достаточно одного выполненного альтернативного предшественника.
        taskService.changeStatus(1, TaskStatus.DONE);
        assertTrue(ids(graphService.getReadyTasks()).contains(3L));
        assertFalse(graphService.isBlocked(3L));
        assertTrue(graphService.findIncompletePredecessors(3L).isEmpty());

        taskService.changeStatus(3, TaskStatus.DONE);
        // Второй альтернативный путь ещё не выполнен, поэтому вернуть первый нельзя.
        ValidationException revert = assertThrows(ValidationException.class,
                () -> taskService.changeStatus(1, TaskStatus.TODO));
        assertTrue(revert.getMessage().contains("3"));
        assertEquals(TaskStatus.DONE, taskRepository.findById(1L).orElseThrow().getStatus());

        // Если выполнены оба альтернативных пути, один из них можно откатить.
        taskService.changeStatus(2, TaskStatus.DONE);
        taskService.changeStatus(1, TaskStatus.TODO);
        assertEquals(TaskStatus.TODO, taskRepository.findById(1L).orElseThrow().getStatus());
        assertEquals(TaskStatus.DONE, taskRepository.findById(3L).orElseThrow().getStatus());
    }

    @Test
    void mixedRequiredAndAlternativeDependenciesNeedAllRequiredAndOneAlternative() {
        addTask(1, "Обязательный", 0, null);
        addTask(2, "Альтернатива A", 0, null);
        addTask(3, "Альтернатива B", 0, null);
        addTask(4, "Цель", 0, null);
        taskService.addDependency(1, 4);
        taskService.addAlternativeDependency(2, 4);
        taskService.addAlternativeDependency(3, 4);

        assertFalse(ids(graphService.getReadyTasks()).contains(4L));
        assertEquals(List.of(1L, 2L, 3L), graphService.findIncompletePredecessors(4L));

        taskService.changeStatus(1, TaskStatus.DONE);
        assertTrue(graphService.isBlocked(4L));
        assertEquals(List.of(2L, 3L), graphService.findIncompletePredecessors(4L));
        String altOnly = graphService.describeIncompletePredecessors(4L);
        assertTrue(altOnly.contains("альтернативных"));
        assertFalse(altOnly.contains("обязательн"));

        taskService.changeStatus(2, TaskStatus.DONE);
        assertFalse(graphService.isBlocked(4L));
        assertTrue(ids(graphService.getReadyTasks()).contains(4L));
        assertTrue(graphService.findIncompletePredecessors(4L).isEmpty());

        taskService.changeStatus(4, TaskStatus.DONE);
        // Обязательный предшественник и группа ИЛИ уже выполнены: откат альтернативы 2
        // допустим, пока альтернатива 3 тоже выполнена, и невозможен до этого.
        assertThrows(ValidationException.class, () -> taskService.changeStatus(2, TaskStatus.TODO));
        taskService.changeStatus(3, TaskStatus.DONE);
        taskService.changeStatus(2, TaskStatus.TODO);
        // А вот откат обязательного предшественника нарушает инвариант цели.
        ValidationException requiredRevert = assertThrows(ValidationException.class,
                () -> taskService.changeStatus(1, TaskStatus.TODO));
        assertTrue(requiredRevert.getMessage().contains("4"));
    }

    @Test
    void optionalDependencyDoesNotSatisfyAlternativeGroup() {
        addTask(1, "Необязательный", 0, null);
        addTask(2, "Альтернатива", 0, null);
        addTask(3, "Цель", 0, null);
        taskService.addOptionalDependency(1, 3);
        taskService.addAlternativeDependency(2, 3);

        // Необязательная связь не входит в ИЛИ-группу и не открывает цель.
        taskService.changeStatus(1, TaskStatus.DONE);
        assertTrue(graphService.isBlocked(3L));
        assertEquals(List.of(2L), graphService.findIncompletePredecessors(3L));

        taskService.changeStatus(2, TaskStatus.DONE);
        assertFalse(graphService.isBlocked(3L));
        taskService.changeStatus(3, TaskStatus.DONE);
        assertEquals(TaskStatus.DONE, taskRepository.findById(3L).orElseThrow().getStatus());
    }

    @Test
    void alternativeDependencyParticipatesInCycleCheck() {
        addTask(1, "A", 0, null);
        addTask(2, "B", 0, null);
        taskService.addAlternativeDependency(1, 2);

        assertTrue(graphService.wouldCreateCycle(2, 1));
        ValidationException cycle = assertThrows(ValidationException.class,
                () -> taskService.addAlternativeDependency(2, 1));
        assertTrue(cycle.getMessage().contains("цикл"));
        assertEquals(List.of(new TaskDependency(1L, 2L, DependencyKind.ALTERNATIVE)),
                dependencyRepository.findAll());
    }

    @Test
    void nestedSubtasksBlockParentCompletionAndNextParentLevelTask() {
        addTask(1, "Родитель", 0, null);
        addChildTask(2, "Подзадача 1", 1L);
        addChildTask(3, "Подзадача 2", 1L);
        addChildTask(4, "Глубокая подзадача", 2L);
        addTask(5, "Следующая на уровне родителя", 0, null);
        taskService.addDependency(1, 5);
        taskService.addExit(4L);
        taskService.addExit(2L);

        // Родителя нельзя отметить выполненным, пока подзадачи не закрыты.
        ValidationException parentDone = assertThrows(ValidationException.class,
                () -> taskService.changeStatus(1, TaskStatus.DONE));
        assertTrue(parentDone.getMessage().contains("подзадачи"));
        assertEquals(TaskStatus.TODO, taskRepository.findById(1L).orElseThrow().getStatus());
        assertTrue(graphService.isBlocked(5L));
        assertTrue(ids(graphService.getBlockedTasks()).contains(5L));
        assertFalse(ids(graphService.getReadyTasks()).contains(5L));

        // Закрытие соседней подзадачи ещё не завершает всю вложенность.
        taskService.changeStatus(3, TaskStatus.DONE);
        assertEquals(TaskStatus.TODO, taskRepository.findById(1L).orElseThrow().getStatus());
        assertTrue(graphService.isBlocked(5L));
        assertEquals(List.of(1L), graphService.findIncompletePredecessors(5L));

        // Глубокая подзадача завершает цепочку снизу вверх: 4 -> 2 -> родитель 1.
        taskService.changeStatus(4, TaskStatus.DONE);
        assertEquals(TaskStatus.DONE, taskRepository.findById(2L).orElseThrow().getStatus());
        assertEquals(TaskStatus.DONE, taskRepository.findById(1L).orElseThrow().getStatus());
        assertTrue(graphService.isEffectivelyDone(1L));
        assertFalse(graphService.isBlocked(5L));
        assertEquals(List.of(5L), ids(graphService.getReadyTasks()));

        taskService.changeStatus(5, TaskStatus.DONE);
        // Пока следующая задача выполнена, нельзя откатывать глубокую подзадачу:
        // это сломало бы эффективную завершённость родителя и зависимую задачу 5.
        ValidationException blockedRevert = assertThrows(ValidationException.class,
                () -> taskService.changeStatus(4, TaskStatus.TODO));
        assertTrue(blockedRevert.getMessage().contains("5"));

        taskService.changeStatus(5, TaskStatus.TODO);
        taskService.changeStatus(4, TaskStatus.TODO);
        assertEquals(TaskStatus.TODO, taskRepository.findById(4L).orElseThrow().getStatus());
        assertEquals(TaskStatus.TODO, taskRepository.findById(2L).orElseThrow().getStatus());
        assertEquals(TaskStatus.IN_PROGRESS, taskRepository.findById(1L).orElseThrow().getStatus());
        assertFalse(graphService.isEffectivelyDone(1L));
        assertTrue(graphService.isBlocked(5L));
    }

    @Test
    void parentDoneWithIncompleteDescendantIsNotEffectivelyDone() {
        addTask(1, "Родитель", 0, null);
        addChildTask(2, "Подзадача", 1L);
        addTask(3, "Следующая", 0, null);
        taskService.addDependency(1, 3);

        // Имитируем несогласованные старые данные: родитель DONE, подзадача TODO.
        Task parent = taskRepository.findById(1L).orElseThrow();
        parent.setStatus(TaskStatus.DONE);
        taskRepository.save(parent);

        assertFalse(graphService.isEffectivelyDone(1L));
        assertFalse(graphService.getCompletedTaskIds().contains(1L));
        assertTrue(graphService.isBlocked(3L));
        assertFalse(ids(graphService.getReadyTasks()).contains(3L));

        taskService.changeStatus(2, TaskStatus.DONE);
        assertTrue(graphService.isEffectivelyDone(1L));
        assertTrue(graphService.getCompletedTaskIds().contains(1L));
        assertFalse(graphService.isBlocked(3L));
        assertTrue(ids(graphService.getReadyTasks()).contains(3L));
    }

    @Test
    void cancelledParentBlocksChildFromStarting() {
        addTask(1, "Отменённый родитель", 0, null);
        addChildTask(2, "Подзадача", 1L);
        taskService.changeStatus(1, TaskStatus.CANCELLED);

        assertTrue(graphService.hasCancelledAncestor(2L));
        assertTrue(graphService.isBlocked(2L));
        ValidationException error = assertThrows(ValidationException.class,
                () -> taskService.changeStatus(2, TaskStatus.IN_PROGRESS));
        assertTrue(error.getMessage().contains("отменена"));
        assertEquals(TaskStatus.TODO, taskRepository.findById(2L).orElseThrow().getStatus());
    }

    private void addTask(long id, String name, int priority, LocalDateTime targetTime) {
        taskRepository.save(new Task(id, name, "", TAG, TaskStatus.TODO, priority, targetTime, UPDATED));
    }

    private void addChildTask(long id, String name, long parentId) {
        taskRepository.save(new Task(id, name, "", TAG, TaskStatus.TODO, 0, null, UPDATED, parentId));
    }

    private static List<Long> ids(List<Task> tasks) {
        return tasks.stream().map(Task::getId).collect(Collectors.toList());
    }

    @Test
    void entriesAllowOnlyDirectChildrenAndDoNotAffectGraph() {
        addTask(1, "Родитель", 0, null);
        addChildTask(2, "Прямой потомок", 1L);
        addChildTask(3, "Внук", 2L);
        addChildTask(4, "Второй потомок", 1L);
        addChildTask(5, "Третий потомок", 1L);

        List<Long> readyBefore = ids(graphService.getReadyTasks());
        taskService.addEntry(1, 2);
        assertTrue(taskService.hasEntry(1, 2));
        assertThrows(ValidationException.class, () -> taskService.addEntry(1, 2));
        assertThrows(ValidationException.class, () -> taskService.addEntry(1, 3));
        assertTrue(dependencyRepository.findAll().isEmpty());
        assertEquals(readyBefore, ids(graphService.getReadyTasks()));

        taskService.addEntry(1, 4);
        assertThrows(ValidationException.class, () -> taskService.changeEntryTarget(1, 2, 4));
        assertTrue(taskService.hasEntry(1, 2));

        taskService.changeEntryTarget(1, 2, 5);
        assertFalse(taskService.hasEntry(1, 2));
        assertTrue(taskService.hasEntry(1, 5));
        assertTrue(taskService.hasEntry(1, 4));

        taskService.deleteTask(1);
        assertTrue(taskService.findAllEntries().isEmpty());
    }

    private static class InMemoryTaskRepository implements TaskRepository {
        private final Map<Long, Task> tasks = new LinkedHashMap<>();

        @Override
        public void save(Task task) {
            tasks.put(task.getId(), task);
        }

        @Override
        public Optional<Task> findById(Long id) {
            return Optional.ofNullable(tasks.get(id));
        }

        @Override
        public List<Task> findAll() {
            return new ArrayList<>(tasks.values());
        }

        @Override
        public void deleteById(Long id) {
            tasks.remove(id);
        }
    }

    private static class InMemoryDependencyRepository implements DependencyRepository {
        private final Set<TaskDependency> edges = new LinkedHashSet<>();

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

    @Test
    void parentCompletesOnlyByGreenExitAndExitRequiresSubtask() {
        addTask(1, "Родитель", 0, null);
        addChildTask(2, "Первая", 1L);
        addChildTask(3, "Вторая", 1L);

        taskService.changeStatus(2L, TaskStatus.DONE);
        taskService.changeStatus(3L, TaskStatus.DONE);
        assertEquals(TaskStatus.TODO, taskRepository.findById(1L).orElseThrow().getStatus());
        assertFalse(graphService.isEffectivelyDone(1L));

        ValidationException rootExit = assertThrows(ValidationException.class,
                () -> taskService.addExit(1L));
        assertTrue(rootExit.getMessage().contains("подзадачи"));

        taskService.addExit(2L);
        assertEquals(TaskStatus.DONE, taskRepository.findById(1L).orElseThrow().getStatus());
        assertTrue(graphService.isEffectivelyDone(1L));
        assertTrue(taskService.isExitGreen(2L));

        taskService.removeExit(2L);
        assertEquals(TaskStatus.IN_PROGRESS, taskRepository.findById(1L).orElseThrow().getStatus());
        assertFalse(graphService.isEffectivelyDone(1L));
    }

    private static class InMemoryEntryRepository implements EntryRepository {
        private final Set<String> entries = new LinkedHashSet<>();

        @Override
        public void add(long parentId, long taskId) {
            entries.add(parentId + ":" + taskId);
        }

        @Override
        public void remove(long parentId, long taskId) {
            entries.remove(parentId + ":" + taskId);
        }

        @Override
        public void removeAllForTask(long taskId) {
            entries.removeIf(key -> {
                String[] parts = key.split(":");
                return Long.parseLong(parts[0]) == taskId || Long.parseLong(parts[1]) == taskId;
            });
        }

        @Override
        public List<TaskEntry> findAll() {
            List<TaskEntry> result = new ArrayList<>();
            for (String key : entries) {
                String[] parts = key.split(":");
                result.add(new TaskEntry(Long.parseLong(parts[0]), Long.parseLong(parts[1])));
            }
            return result;
        }
    }

    private static class InMemoryExitRepository implements ExitRepository {
        private final Set<Long> taskIds = new LinkedHashSet<>();

        @Override
        public void add(long taskId) {
            taskIds.add(taskId);
        }

        @Override
        public void remove(long taskId) {
            taskIds.remove(taskId);
        }

        @Override
        public void removeAllForTask(long taskId) {
            taskIds.remove(taskId);
        }

        @Override
        public List<Long> findAllTaskIds() {
            return new ArrayList<>(taskIds);
        }
    }
}
