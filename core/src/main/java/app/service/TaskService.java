package app.service;

import app.exception.ValidationException;
import app.instruments.TaskIdGenerator;
import app.model.DependencyKind;
import app.model.Task;
import app.model.TaskDependency;
import app.model.TaskEntry;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.model.TaskTree;
import app.repository.ArrowRouteRepository;
import app.repository.DependencyRepository;
import app.repository.EntryRepository;
import app.repository.ExitRepository;
import app.repository.LayoutRepository;
import app.repository.TaskRepository;
import app.repository.TransactionRunner;
import app.repository.TreeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class TaskService {

    public static final int MAX_DEPTH = 10;

    private static final Logger log = LoggerFactory.getLogger(TaskService.class);

    private final TaskRepository taskRepository;
    private final DependencyRepository dependencyRepository;
    private final LayoutRepository layoutRepository;
    private final TreeRepository treeRepository;
    private final ExitRepository exitRepository;
    private final EntryRepository entryRepository;
    private final TransactionRunner transactionRunner;
    private final GraphService graphService;

    public TaskService(
            TaskRepository taskRepository,
            DependencyRepository dependencyRepository,
            LayoutRepository layoutRepository,
            TransactionRunner transactionRunner
    ) {
        this(taskRepository, dependencyRepository, layoutRepository, null, null, null, transactionRunner);
    }

    public TaskService(
            TaskRepository taskRepository,
            DependencyRepository dependencyRepository,
            LayoutRepository layoutRepository,
            TreeRepository treeRepository,
            TransactionRunner transactionRunner
    ) {
        this(taskRepository, dependencyRepository, layoutRepository, treeRepository, null, null, transactionRunner);
    }

    public TaskService(
            TaskRepository taskRepository,
            DependencyRepository dependencyRepository,
            LayoutRepository layoutRepository,
            TreeRepository treeRepository,
            ExitRepository exitRepository,
            TransactionRunner transactionRunner
    ) {
        this(taskRepository, dependencyRepository, layoutRepository, treeRepository,
                exitRepository, null, transactionRunner);
    }

    public TaskService(
            TaskRepository taskRepository,
            DependencyRepository dependencyRepository,
            LayoutRepository layoutRepository,
            TreeRepository treeRepository,
            ExitRepository exitRepository,
            EntryRepository entryRepository,
            TransactionRunner transactionRunner
    ) {
        this.taskRepository = Objects.requireNonNull(taskRepository, "taskRepository");
        this.dependencyRepository = dependencyRepository;
        this.layoutRepository = layoutRepository;
        this.treeRepository = treeRepository;
        this.exitRepository = exitRepository;
        this.entryRepository = entryRepository;
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.graphService = dependencyRepository != null
                ? new GraphService(taskRepository, dependencyRepository)
                : null;
    }

    public boolean supportsTrees() {
        return treeRepository != null;
    }

    public Task createTask(
            String name,
            String description,
            TaskTag tag,
            int priority,
            LocalDateTime targetTime
    ) {
        return createTask(name, description, tag, priority, targetTime, null, null);
    }

    public Task createTask(
            String name,
            String description,
            TaskTag tag,
            int priority,
            LocalDateTime targetTime,
            Long parentId
    ) {
        return createTask(name, description, tag, priority, targetTime, parentId, null);
    }

    /**
     * Создаёт задачу. Если parentId == null, задача становится корневой и попадает в treeId
     * (по умолчанию — в основное дерево «НАЧАЛО»). Подзадача всегда наследует дерево родителя.
     */
    public Task createTask(
            String name,
            String description,
            TaskTag tag,
            int priority,
            LocalDateTime targetTime,
            Long parentId,
            Long treeId
    ) {
        long id = TaskIdGenerator.nextId();
        Map<Long, Task> byId = loadTasksById();
        validateParentAssignment(id, parentId, byId);
        Long resolvedTreeId = resolveTreeForNewTask(parentId, treeId, byId);
        Task task = new Task(
                id,
                name,
                description,
                tag,
                TaskStatus.TODO,
                priority,
                targetTime,
                LocalDateTime.now(),
                parentId,
                resolvedTreeId
        );
        TaskValidator.validate(task);
        taskRepository.save(task);
        log.info("Создана задача {}: {} (parentId={}, treeId={})",
                task.getId(), task.getName(), parentId, resolvedTreeId);
        return task;
    }

    private Long resolveTreeForNewTask(Long parentId, Long treeId, Map<Long, Task> byId) {
        if (parentId != null) {
            Task parent = byId.get(parentId);
            Long parentTreeId = parent == null ? null : parent.getTreeId();
            if (treeRepository != null) {
                if (parentTreeId == null) {
                    parentTreeId = mainTreeId();
                }
                if (treeId != null && !Objects.equals(treeId, parentTreeId)) {
                    throw new ValidationException(
                            "Подзадача должна принадлежать тому же дереву, что и родительская задача"
                    );
                }
                return parentTreeId;
            }
            return parentTreeId != null ? parentTreeId : treeId;
        }
        if (treeRepository == null) {
            return treeId;
        }
        if (treeId == null) {
            return mainTreeId();
        }
        treeRepository.findById(treeId)
                .orElseThrow(() -> new ValidationException("Дерево не найдено: " + treeId));
        return treeId;
    }

    public Task updateTask(Task task) {
        TaskValidator.validate(task);
        Map<Long, Task> byId = loadTasksById();
        Task stored = task.getId() == null ? null : byId.get(task.getId());
        if (stored != null && !Objects.equals(stored.getParentId(), task.getParentId())) {
            validateParentAssignment(task.getId(), task.getParentId(), byId);
        }
        if (task.getParentId() != null) {
            Task parent = byId.get(task.getParentId());
            if (parent != null && parent.getTreeId() != null) {
                task.setTreeId(parent.getTreeId());
            }
        }
        if (dependencyRepository != null && task.getId() != null && stored != null
                && stored.getStatus() != task.getStatus()) {
            validateStatusTransition(task.getId(), stored.getStatus(), task.getStatus());
        }
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        log.info("Обновлена задача {}: {}", task.getId(), task.getName());
        if (dependencyRepository != null && graphService != null
                && stored != null && stored.getStatus() != task.getStatus()) {
            syncAncestorsAfterStatusChange(task.getId(), stored.getStatus(), task.getStatus());
        }
        return task;
    }

    public void setParent(long taskId, Long parentId) {
        Runnable action = () -> {
            Map<Long, Task> byId = loadTasksById();
            Task task = byId.get(taskId);
            if (task == null) {
                throw new ValidationException("Задача не найдена: " + taskId);
            }
            if (Objects.equals(task.getParentId(), parentId)) {
                return;
            }
            validateParentAssignment(taskId, parentId, byId);
            List<Long> subtreeIds = collectSubtreeIds(taskId, byId);

            Long newTreeId = task.getTreeId();
            if (parentId != null) {
                Task parent = byId.get(parentId);
                newTreeId = parent.getTreeId();
                if (treeRepository != null && newTreeId == null) {
                    newTreeId = mainTreeId();
                }
            } else if (treeRepository != null && newTreeId == null) {
                newTreeId = mainTreeId();
            }

            task.setParentId(parentId);
            if (newTreeId != null) {
                task.setTreeId(newTreeId);
            }
            TaskValidator.validate(task);
            task.setUpdatedAt(LocalDateTime.now());
            taskRepository.save(task);

            if (newTreeId != null) {
                for (int i = 1; i < subtreeIds.size(); i++) {
                    Task descendant = byId.get(subtreeIds.get(i));
                    if (descendant == null || Objects.equals(descendant.getTreeId(), newTreeId)) {
                        continue;
                    }
                    descendant.setTreeId(newTreeId);
                    descendant.setUpdatedAt(LocalDateTime.now());
                    taskRepository.save(descendant);
                }
            }
        };
        transactionRunner.execute(action);
        log.info("Задача {} перемещена в родителя {}", taskId, parentId);
    }

    private void validateParentAssignment(long taskId, Long parentId, Map<Long, Task> byId) {
        if (parentId == null) {
            return;
        }
        if (parentId == taskId) {
            throw new ValidationException("Задача не может быть подзадачей самой себя: " + taskId);
        }
        if (!byId.containsKey(parentId)) {
            throw new ValidationException("Родительская задача не найдена: " + parentId);
        }
        Task parentTask = byId.get(parentId);
        if (parentTask.getStatus() == TaskStatus.DONE || parentTask.getStatus() == TaskStatus.CANCELLED) {
            throw new ValidationException(
                    "Нельзя добавить подзадачу в " + (parentTask.getStatus() == TaskStatus.DONE
                            ? "выполненную" : "отменённую")
                            + " задачу " + parentId + ": сначала верните её в работу"
            );
        }
        Set<Long> visited = new HashSet<>();
        Long current = parentId;
        int parentDepth = 0;
        while (current != null) {
            if (current == taskId) {
                throw new ValidationException(
                        "Нельзя сделать задачу " + taskId + " подзадачей её потомка " + parentId
                );
            }
            if (!visited.add(current)) {
                throw new ValidationException("Иерархия задач содержит цикл около задачи " + current);
            }
            parentDepth++;
            Task currentTask = byId.get(current);
            current = currentTask == null ? null : currentTask.getParentId();
        }
        int subtreeDepth = maxSubtreeDepth(taskId, byId);
        if (parentDepth + subtreeDepth > MAX_DEPTH) {
            throw new ValidationException(
                    "Превышена максимальная глубина вложенности подзадач: "
                            + MAX_DEPTH + " уровней (получилось бы " + (parentDepth + subtreeDepth) + ")"
            );
        }
    }

    private int maxSubtreeDepth(long rootId, Map<Long, Task> byId) {
        if (!byId.containsKey(rootId)) {
            return 1;
        }
        Map<Long, List<Long>> children = new HashMap<>();
        for (Task task : byId.values()) {
            if (task.getParentId() != null) {
                children.computeIfAbsent(task.getParentId(), key -> new ArrayList<>()).add(task.getId());
            }
        }
        int maxDepth = 1;
        Deque<long[]> stack = new ArrayDeque<>();
        Set<Long> visited = new HashSet<>();
        stack.push(new long[]{rootId, 1});
        while (!stack.isEmpty()) {
            long[] current = stack.pop();
            if (!visited.add(current[0])) {
                continue;
            }
            int depth = (int) current[1];
            maxDepth = Math.max(maxDepth, depth);
            for (Long childId : children.getOrDefault(current[0], List.of())) {
                stack.push(new long[]{childId, depth + 1L});
            }
        }
        return maxDepth;
    }

    private List<Long> collectSubtreeIds(long rootId, Map<Long, Task> byId) {
        Map<Long, List<Long>> children = new HashMap<>();
        for (Task task : byId.values()) {
            if (task.getParentId() != null) {
                children.computeIfAbsent(task.getParentId(), key -> new ArrayList<>()).add(task.getId());
            }
        }
        List<Long> result = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        Deque<Long> stack = new ArrayDeque<>();
        stack.push(rootId);
        while (!stack.isEmpty()) {
            Long current = stack.pop();
            if (!visited.add(current)) {
                continue;
            }
            result.add(current);
            List<Long> childIds = children.get(current);
            if (childIds != null) {
                for (int i = childIds.size() - 1; i >= 0; i--) {
                    stack.push(childIds.get(i));
                }
            }
        }
        return result;
    }

    public int depthOf(long taskId) {
        Map<Long, Task> byId = loadTasksById();
        Task task = byId.get(taskId);
        if (task == null) {
            throw new ValidationException("Задача не найдена: " + taskId);
        }
        int depth = 0;
        Set<Long> seen = new HashSet<>();
        Task current = task;
        while (current != null && seen.add(current.getId())) {
            depth++;
            current = current.getParentId() == null ? null : byId.get(current.getParentId());
        }
        return depth;
    }

    public Task changeStatus(long id, TaskStatus newStatus) {
        if (newStatus == null) {
            throw new ValidationException("Статус задачи не может быть null");
        }
        Task task = taskRepository.findById(id)
                .orElseThrow(() -> new ValidationException("Задача не найдена: " + id));
        TaskStatus oldStatus = task.getStatus();
        if (dependencyRepository != null && graphService != null) {
            validateStatusTransition(id, oldStatus, newStatus);
        }
        task.setStatus(newStatus);
        taskRepository.save(task);
        log.info("Статус задачи {} изменён на {}", id, newStatus);
        if (dependencyRepository != null && graphService != null && oldStatus != newStatus) {
            syncAncestorsAfterStatusChange(id, oldStatus, newStatus);
        }
        // Готовность не хранится и всегда пересчитывается через GraphService по запросу UI.
        return task;
    }

    private void validateStatusTransition(long id, TaskStatus oldStatus, TaskStatus newStatus) {
        if (newStatus == TaskStatus.IN_PROGRESS || newStatus == TaskStatus.DONE) {
            List<Long> incompletePredecessors = graphService.findIncompletePredecessors(id);
            if (!incompletePredecessors.isEmpty()) {
                String reason = graphService.describeIncompletePredecessors(id);
                throw new ValidationException(newStatus == TaskStatus.IN_PROGRESS
                        ? "Нельзя начать задачу " + id + ": она заблокирована — " + reason
                        : "Нельзя выполнить задачу " + id + ": сначала " + reason);
            }
            if (graphService.hasCancelledAncestor(id)) {
                throw new ValidationException(newStatus == TaskStatus.IN_PROGRESS
                        ? "Нельзя начать задачу " + id + ": родительская задача отменена"
                        : "Нельзя выполнить задачу " + id + ": родительская задача отменена");
            }
            if (newStatus == TaskStatus.DONE) {
                List<Long> incompleteChildren = graphService.findIncompleteChildren(id);
                if (!incompleteChildren.isEmpty() && !hasGreenExit(id)) {
                    throw new ValidationException(
                            "Нельзя выполнить задачу " + id
                                    + ": завершите подзадачи " + incompleteChildren
                                    + " до зелёной стрелки выхода из подгруппы"
                    );
                }
            }
        }
        if (oldStatus == TaskStatus.DONE && newStatus != TaskStatus.DONE) {
            Set<Long> affected = collectDoneAncestors(id);
            List<Long> doneDependents = graphService.findDoneDependentsAffectedByRevert(affected);
            if (!doneDependents.isEmpty()) {
                throw new ValidationException(
                        "Нельзя изменить статус задачи " + id
                                + ": от неё зависят уже выполненные задачи " + doneDependents
                );
            }
        }
    }

    private Set<Long> collectDoneAncestors(long id) {
        Map<Long, Task> byId = loadTasksById();
        Set<Long> affected = new LinkedHashSet<>();
        affected.add(id);
        Task current = byId.get(id);
        Set<Long> visited = new HashSet<>();
        while (current != null && current.getParentId() != null && visited.add(current.getId())) {
            Task parent = byId.get(current.getParentId());
            if (parent == null || parent.getStatus() != TaskStatus.DONE) {
                break;
            }
            affected.add(parent.getId());
            current = parent;
        }
        return affected;
    }

    /**
     * Синхронизирует статусы родителей после изменения статуса подзадачи.
     * Родитель автоматически становится DONE только когда зелёной становится
     * хотя бы одна явная стрелка выхода из его подгруппы (задача-источник выхода
     * эффективно выполнена). Без стрелки выхода родитель не завершается сам.
     */
    private void syncAncestorsAfterStatusChange(long id, TaskStatus oldStatus, TaskStatus newStatus) {
        if (newStatus == TaskStatus.DONE && oldStatus != TaskStatus.DONE) {
            propagateDoneViaExits(id);
        } else if (oldStatus == TaskStatus.DONE && newStatus != TaskStatus.DONE) {
            reopenDoneViaExits(id);
        }
    }

    private void propagateDoneViaExits(long id) {
        Map<Long, Task> byId = loadTasksById();
        Task current = byId.get(id);
        Set<Long> visited = new HashSet<>();
        while (current != null && current.getParentId() != null && visited.add(current.getId())) {
            Task parent = byId.get(current.getParentId());
            if (parent == null) {
                break;
            }
            if (!hasGreenExit(parent.getId(), byId)) {
                break;
            }
            if (parent.getStatus() != TaskStatus.DONE && parent.getStatus() != TaskStatus.CANCELLED) {
                parent.setStatus(TaskStatus.DONE);
                parent.setUpdatedAt(LocalDateTime.now());
                taskRepository.save(parent);
                log.info("Задача {} автоматически выполнена: стрелка выхода из подгруппы зелёная", parent.getId());
            }
            current = parent;
        }
    }

    private void reopenDoneViaExits(long id) {
        Map<Long, Task> byId = loadTasksById();
        Task current = byId.get(id);
        Set<Long> visited = new HashSet<>();
        while (current != null && current.getParentId() != null && visited.add(current.getId())) {
            Task parent = byId.get(current.getParentId());
            if (parent == null || parent.getStatus() != TaskStatus.DONE) {
                break;
            }
            if (hasGreenExit(parent.getId(), byId)) {
                break;
            }
            long parentId = parent.getId();
            boolean hasActiveChild = byId.values().stream()
                    .filter(task -> Objects.equals(task.getParentId(), parentId))
                    .anyMatch(child -> child.getStatus() == TaskStatus.IN_PROGRESS
                            || child.getStatus() == TaskStatus.DONE);
            parent.setStatus(hasActiveChild ? TaskStatus.IN_PROGRESS : TaskStatus.TODO);
            parent.setUpdatedAt(LocalDateTime.now());
            taskRepository.save(parent);
            log.info("Задача {} возвращена в работу: стрелка выхода из подгруппы больше не зелёная", parentId);
            current = parent;
        }
    }

    /** Есть ли у родителя зелёная стрелка выхода (источник выхода эффективно выполнен). */
    private boolean hasGreenExit(long parentId) {
        return hasGreenExit(parentId, loadTasksById());
    }

    private boolean hasGreenExit(long parentId, Map<Long, Task> byId) {
        if (exitRepository == null || graphService == null) {
            return false;
        }
        for (Long exitTaskId : exitRepository.findAllTaskIds()) {
            Task source = byId.get(exitTaskId);
            if (source != null
                    && Objects.equals(source.getParentId(), parentId)
                    && graphService.isEffectivelyDone(exitTaskId)) {
                return true;
            }
        }
        return false;
    }

    public boolean supportsExits() {
        return exitRepository != null;
    }

    public List<Long> findExitTaskIds() {
        return exitRepository == null ? List.of() : List.copyOf(exitRepository.findAllTaskIds());
    }

    public boolean isExitGreen(long taskId) {
        return exitRepository != null
                && exitRepository.exists(taskId)
                && graphService != null
                && graphService.isEffectivelyDone(taskId);
    }

    /** Создаёт явную стрелку выхода из подгруппы от указанной задачи к низу экрана. */
    public void addExit(long taskId) {
        if (exitRepository == null) {
            throw new IllegalStateException("ExitRepository не настроен для TaskService");
        }
        Task task = taskRepository.findById(taskId)
                .orElseThrow(() -> new ValidationException("Задача не найдена: " + taskId));
        if (task.getParentId() == null) {
            throw new ValidationException("Стрелка выхода доступна только для подзадачи");
        }
        exitRepository.add(taskId);
        log.info("Добавлена стрелка выхода из подгруппы от задачи {}", taskId);
        if (task.getStatus() == TaskStatus.DONE && graphService != null) {
            propagateDoneViaExits(taskId);
        }
    }

    public void removeExit(long taskId) {
        if (exitRepository == null) {
            throw new IllegalStateException("ExitRepository не настроен для TaskService");
        }
        exitRepository.remove(taskId);
        log.info("Удалена стрелка выхода из подгруппы от задачи {}", taskId);
        if (graphService != null) {
            reopenDoneViaExits(taskId);
        }
    }

    public boolean supportsEntries() {
        return entryRepository != null;
    }

    public List<TaskEntry> findAllEntries() {
        return entryRepository == null ? List.of() : List.copyOf(entryRepository.findAll());
    }

    public boolean hasEntry(long parentId, long taskId) {
        return entryRepository != null && entryRepository.exists(parentId, taskId);
    }

    /**
     * Добавляет визуальную входную линию от заголовка родителя к его прямой подзадаче.
     * Линия не участвует в блокировках и автоматическом завершении.
     */
    public void addEntry(long parentId, long taskId) {
        if (entryRepository == null) {
            throw new IllegalStateException("EntryRepository не настроен для TaskService");
        }
        if (parentId == taskId) {
            throw new ValidationException("Задача не может входить сама в себя");
        }
        Task parent = taskRepository.findById(parentId)
                .orElseThrow(() -> new ValidationException("Задача не найдена: " + parentId));
        Task task = taskRepository.findById(taskId)
                .orElseThrow(() -> new ValidationException("Задача не найдена: " + taskId));
        if (!Objects.equals(task.getParentId(), parent.getId())) {
            throw new ValidationException("Входная линия строится только к прямой подзадаче");
        }
        if (entryRepository.exists(parentId, taskId)) {
            throw new ValidationException("Такая входная линия уже существует");
        }
        entryRepository.add(parentId, taskId);
        log.info("Добавлена входная линия {} -> {}", parentId, taskId);
    }

    /** Переводит входную линию родителя с одной подзадачи на другую. */
    public void changeEntryTarget(long parentId, long oldTaskId, long newTaskId) {
        if (entryRepository == null) {
            throw new IllegalStateException("EntryRepository не настроен для TaskService");
        }
        if (oldTaskId == newTaskId) {
            return;
        }
        Runnable action = () -> {
            Task parent = taskRepository.findById(parentId)
                    .orElseThrow(() -> new ValidationException("Задача не найдена: " + parentId));
            Task target = taskRepository.findById(newTaskId)
                    .orElseThrow(() -> new ValidationException("Задача не найдена: " + newTaskId));
            if (!Objects.equals(target.getParentId(), parent.getId())) {
                throw new ValidationException("Входная линия строится только к прямой подзадаче");
            }
            if (!entryRepository.exists(parentId, oldTaskId)) {
                throw new ValidationException("Входная линия не найдена: " + parentId + " -> " + oldTaskId);
            }
            if (entryRepository.exists(parentId, newTaskId)) {
                throw new ValidationException("Такая входная линия уже существует");
            }
            entryRepository.add(parentId, newTaskId);
            entryRepository.remove(parentId, oldTaskId);
        };
        transactionRunner.execute(action);
        deleteManualRoute(ArrowRouteRepository.KIND_ENTRY, parentId, oldTaskId);
        log.info("Цель входной линии {} изменена: {} -> {}", parentId, oldTaskId, newTaskId);
    }

    public void removeEntry(long parentId, long taskId) {
        if (entryRepository == null) {
            throw new IllegalStateException("EntryRepository не настроен для TaskService");
        }
        if (!entryRepository.exists(parentId, taskId)) {
            throw new ValidationException("Входная линия не найдена: " + parentId + " -> " + taskId);
        }
        entryRepository.remove(parentId, taskId);
        deleteManualRoute(ArrowRouteRepository.KIND_ENTRY, parentId, taskId);
        log.info("Удалена входная линия {} -> {}", parentId, taskId);
    }

    public void deleteTask(long id) {
        int[] removedCount = {0};
        Runnable action = () -> {
            List<Long> subtreeIds = findSubtreeIds(id);
            removedCount[0] = subtreeIds.size();
            for (Long subtreeId : subtreeIds) {
                if (dependencyRepository != null) {
                    dependencyRepository.removeAllForTask(subtreeId);
                }
                if (layoutRepository != null) {
                    layoutRepository.deletePosition(subtreeId);
                }
                deleteArrowRoutesForTask(subtreeId);
                if (exitRepository != null) {
                    exitRepository.removeAllForTask(subtreeId);
                }
                if (entryRepository != null) {
                    entryRepository.removeAllForTask(subtreeId);
                }
            }
            // Сначала удаляем самых глубоких потомков, затем родителя.
            for (int i = subtreeIds.size() - 1; i >= 0; i--) {
                taskRepository.deleteById(subtreeIds.get(i));
            }
        };
        transactionRunner.execute(action);
        log.info("Удалена задача {} (всего задач в поддереве: {})", id, removedCount[0]);
    }

    public Optional<Task> findById(long id) {
        return taskRepository.findById(id);
    }

    public List<Task> findAll() {
        return taskRepository.findAll();
    }

    public List<Task> findChildren(long parentId) {
        return taskRepository.findAll().stream()
                .filter(task -> Objects.equals(task.getParentId(), parentId))
                .toList();
    }

    public List<Long> findSubtreeIds(long rootId) {
        List<Task> all = taskRepository.findAll();
        Map<Long, List<Long>> childrenByParent = new HashMap<>();
        boolean rootExists = false;
        for (Task task : all) {
            if (task.getId() == rootId) {
                rootExists = true;
            }
            if (task.getParentId() != null) {
                childrenByParent.computeIfAbsent(task.getParentId(), key -> new ArrayList<>())
                        .add(task.getId());
            }
        }
        if (!rootExists) {
            throw new ValidationException("Задача не найдена: " + rootId);
        }
        List<Long> result = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        Deque<Long> stack = new ArrayDeque<>();
        stack.push(rootId);
        while (!stack.isEmpty()) {
            Long current = stack.pop();
            if (!visited.add(current)) {
                continue;
            }
            result.add(current);
            List<Long> children = childrenByParent.get(current);
            if (children != null) {
                for (int i = children.size() - 1; i >= 0; i--) {
                    stack.push(children.get(i));
                }
            }
        }
        return result;
    }

    // ---------- Деревья жизни ----------

    private TreeRepository requireTreeRepository() {
        if (treeRepository == null) {
            throw new IllegalStateException("TreeRepository не настроен для TaskService");
        }
        return treeRepository;
    }

    public List<TaskTree> findAllTrees() {
        return requireTreeRepository().findAll();
    }

    public Optional<TaskTree> findMainTree() {
        return requireTreeRepository().findMain();
    }

    public Optional<TaskTree> findTree(long treeId) {
        return requireTreeRepository().findById(treeId);
    }

    public TaskTree ensureMainTree() {
        TreeRepository repository = requireTreeRepository();
        return repository.findMain().orElseGet(() -> {
            TaskTree created = new TaskTree(TaskIdGenerator.nextId(), TaskTree.MAIN_NAME, true, 0.0, 0.0);
            repository.save(created);
            log.info("Создано основное дерево «{}» (id={})", created.name(), created.id());
            return created;
        });
    }

    private long mainTreeId() {
        return ensureMainTree().id();
    }

    public TaskTree createTree(String name) {
        TreeRepository repository = requireTreeRepository();
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            throw new ValidationException("Название дерева не может быть пустым");
        }
        if (trimmed.length() > 100) {
            throw new ValidationException("Название дерева не должно превышать 100 символов");
        }
        ensureMainTree();
        List<TaskTree> existing = repository.findAll();
        for (TaskTree tree : existing) {
            if (tree.name().equalsIgnoreCase(trimmed)) {
                throw new ValidationException("Дерево с названием «" + trimmed + "» уже существует");
            }
        }
        double maxX = existing.stream().mapToDouble(TaskTree::x).max().orElse(0.0);
        double minY = existing.stream().mapToDouble(TaskTree::y).min().orElse(0.0);
        TaskTree created = new TaskTree(
                TaskIdGenerator.nextId(),
                trimmed,
                false,
                maxX + 980.0,
                minY
        );
        repository.save(created);
        log.info("Создано дерево {}: {}", created.id(), created.name());
        return created;
    }

    public void moveTree(long treeId, double x, double y) {
        TreeRepository repository = requireTreeRepository();
        TaskTree tree = repository.findById(treeId)
                .orElseThrow(() -> new ValidationException("Дерево не найдено: " + treeId));
        repository.save(tree.withPosition(x, y));
    }

    public List<Task> findTreeTasks(long treeId) {
        List<Task> all = taskRepository.findAll();
        Map<Long, Task> byId = new LinkedHashMap<>();
        for (Task task : all) {
            byId.put(task.getId(), task);
        }
        return all.stream()
                .filter(task -> Objects.equals(effectiveTreeId(task, byId), treeId))
                .toList();
    }

    public void deleteTree(long treeId) {
        TreeRepository repository = requireTreeRepository();
        Runnable action = () -> {
            TaskTree tree = repository.findById(treeId)
                    .orElseThrow(() -> new ValidationException("Дерево не найдено: " + treeId));
            if (tree.main()) {
                throw new ValidationException("Основное дерево «" + tree.name() + "» нельзя удалить");
            }
            Map<Long, Task> byId = loadTasksById();
            List<Task> inTree = byId.values().stream()
                    .filter(task -> Objects.equals(effectiveTreeId(task, byId), treeId))
                    .toList();
            for (Task task : inTree) {
                if (dependencyRepository != null) {
                    dependencyRepository.removeAllForTask(task.getId());
                }
                if (layoutRepository != null) {
                    layoutRepository.deletePosition(task.getId());
                }
                deleteArrowRoutesForTask(task.getId());
                if (exitRepository != null) {
                    exitRepository.removeAllForTask(task.getId());
                }
                if (entryRepository != null) {
                    entryRepository.removeAllForTask(task.getId());
                }
            }
            List<Task> ordered = new ArrayList<>(inTree);
            ordered.sort(Comparator.comparingInt((Task task) -> depthInMap(task, byId)).reversed());
            for (Task task : ordered) {
                taskRepository.deleteById(task.getId());
            }
            repository.deleteById(treeId);
        };
        transactionRunner.execute(action);
        log.info("Удалено дерево {} вместе с задачами", treeId);
    }

    public void mergeTree(long sourceTreeId, long targetTreeId) {
        TreeRepository repository = requireTreeRepository();
        Runnable action = () -> {
            TaskTree source = repository.findById(sourceTreeId)
                    .orElseThrow(() -> new ValidationException("Дерево не найдено: " + sourceTreeId));
            TaskTree target = repository.findById(targetTreeId)
                    .orElseThrow(() -> new ValidationException("Дерево не найдено: " + targetTreeId));
            if (Objects.equals(source.id(), target.id())) {
                throw new ValidationException("Нельзя слить дерево само с собой");
            }
            if (source.main()) {
                throw new ValidationException(
                        "Основное дерево «" + source.name() + "» нельзя слить с другим деревом"
                );
            }
            Map<Long, Task> byId = loadTasksById();
            List<Task> inTree = byId.values().stream()
                    .filter(task -> Objects.equals(effectiveTreeId(task, byId), sourceTreeId))
                    .toList();
            for (Task task : inTree) {
                task.setTreeId(target.id());
                task.setUpdatedAt(LocalDateTime.now());
                taskRepository.save(task);
            }
            repository.deleteById(source.id());
        };
        transactionRunner.execute(action);
        log.info("Дерево {} слито с деревом {}", sourceTreeId, targetTreeId);
    }

    public void mergeIntoMain(long sourceTreeId) {
        long mainId = mainTreeId();
        mergeTree(sourceTreeId, mainId);
    }

    private Long effectiveTreeId(Task task, Map<Long, Task> byId) {
        Set<Long> seen = new HashSet<>();
        Task current = task;
        while (current != null && seen.add(current.getId())) {
            if (current.getTreeId() != null) {
                return current.getTreeId();
            }
            current = current.getParentId() == null ? null : byId.get(current.getParentId());
        }
        return null;
    }

    private int depthInMap(Task task, Map<Long, Task> byId) {
        int depth = 0;
        Set<Long> seen = new HashSet<>();
        Task current = task;
        while (current != null && seen.add(current.getId())) {
            depth++;
            current = current.getParentId() == null ? null : byId.get(current.getParentId());
        }
        return depth;
    }

    private Map<Long, Task> loadTasksById() {
        Map<Long, Task> byId = new LinkedHashMap<>();
        for (Task task : taskRepository.findAll()) {
            byId.put(task.getId(), task);
        }
        return byId;
    }

    public void addDependency(long fromId, long toId) {
        addDependency(fromId, toId, DependencyKind.REQUIRED);
    }

    /**
     * Добавляет зависимость указанного типа. OPTIONAL показывается пунктиром и не
     * блокирует цель, ALTERNATIVE образует группу «хотя бы один из путей», REQUIRED
     * требует выполнения каждого обязательного предшественника. Все типы участвуют
     * в проверке циклов и в раскладке.
     */
    public void addDependency(long fromId, long toId, DependencyKind kind) {
        requireDependencyRepository();
        DependencyKind effectiveKind = kind == null ? DependencyKind.REQUIRED : kind;
        Runnable action = () -> {
            validateNewDependency(fromId, toId, effectiveKind);
            dependencyRepository.add(fromId, toId, effectiveKind);
        };

        transactionRunner.execute(action);
        log.info("Добавлена зависимость {} ({} -> {})", effectiveKind, fromId, toId);
    }

    public void addOptionalDependency(long fromId, long toId) {
        addDependency(fromId, toId, DependencyKind.OPTIONAL);
    }

    public void addAlternativeDependency(long fromId, long toId) {
        addDependency(fromId, toId, DependencyKind.ALTERNATIVE);
    }

    /**
     * Меняет тип существующей зависимости. Перевод в блокирующий тип (REQUIRED или
     * ALTERNATIVE) запрещён, если целевая задача уже начата или выполнена, а
     * предшественник ещё не выполнен: иначе статус задачи нарушил бы инвариант.
     */
    public void setDependencyKind(long fromId, long toId, DependencyKind kind) {
        requireDependencyRepository();
        DependencyKind effectiveKind = kind == null ? DependencyKind.REQUIRED : kind;
        Runnable action = () -> {
            TaskDependency existing = findDependency(fromId, toId)
                    .orElseThrow(() -> new ValidationException(
                            "Зависимость не найдена: " + fromId + " -> " + toId));
            if (existing.kind() == effectiveKind) {
                return;
            }
            if (effectiveKind.blocking()) {
                Task fromTask = taskRepository.findById(fromId)
                        .orElseThrow(() -> new ValidationException("Задача не найдена: " + fromId));
                Task toTask = taskRepository.findById(toId)
                        .orElseThrow(() -> new ValidationException("Задача не найдена: " + toId));
                if ((toTask.getStatus() == TaskStatus.IN_PROGRESS || toTask.getStatus() == TaskStatus.DONE)
                        && !graphService.isEffectivelyDone(fromTask.getId())) {
                    throw new ValidationException(
                            "Нельзя сделать зависимость обязательной или альтернативной: задача " + toId
                                    + " уже начата или выполнена, а предшественник " + fromId
                                    + " ещё не выполнен"
                    );
                }
            }
            dependencyRepository.updateKind(fromId, toId, effectiveKind);
        };

        transactionRunner.execute(action);
        log.info("Тип зависимости {} -> {} изменён на {}", fromId, toId, effectiveKind);
    }

    /**
     * Переводит существующую зависимость fromId -> oldToId на другую цель newToId.
     * Проверки те же, что при добавлении новой связи (существование задач, отсутствие
     * дубликата и цикла, правило статуса DONE), тип связи сохраняется, а замена
     * выполняется в одной транзакции: при любой ошибке старая зависимость остаётся нетронутой.
     */
    public void changeDependencyTarget(long fromId, long oldToId, long newToId) {
        requireDependencyRepository();
        if (oldToId == newToId) {
            return;
        }
        Runnable action = () -> {
            TaskDependency existing = findDependency(fromId, oldToId)
                    .orElseThrow(() -> new ValidationException(
                            "Зависимость не найдена: " + fromId + " -> " + oldToId));
            validateNewDependency(fromId, newToId, existing.kind());
            dependencyRepository.add(fromId, newToId, existing.kind());
            dependencyRepository.remove(fromId, oldToId);
        };

        transactionRunner.execute(action);
        deleteManualRoute(ArrowRouteRepository.KIND_DEPENDENCY, fromId, oldToId);
        log.info("Цель зависимости {} изменена: {} -> {}", fromId, oldToId, newToId);
    }

    private void validateNewDependency(long fromId, long toId, DependencyKind kind) {
        if (fromId == toId) {
            throw new ValidationException("Задача не может зависеть от самой себя: " + fromId);
        }
        Task fromTask = taskRepository.findById(fromId)
                .orElseThrow(() -> new ValidationException("Задача не найдена: " + fromId));
        Task toTask = taskRepository.findById(toId)
                .orElseThrow(() -> new ValidationException("Задача не найдена: " + toId));
        if (findDependency(fromId, toId).isPresent()) {
            throw new ValidationException("Зависимость уже существует: " + fromId + " -> " + toId);
        }
        if (graphService.wouldCreateCycle(fromId, toId)) {
            throw new ValidationException(
                    "Добавление зависимости создаст цикл: " + fromId + " -> " + toId
            );
        }
        if (kind.blocking()
                && (toTask.getStatus() == TaskStatus.IN_PROGRESS || toTask.getStatus() == TaskStatus.DONE)
                && !graphService.isEffectivelyDone(fromId)) {
            String targetState = toTask.getStatus() == TaskStatus.DONE
                    ? "уже выполнена"
                    : "уже начата";
            throw new ValidationException(
                    "Нельзя добавить зависимость " + fromId + " -> " + toId
                            + ": задача " + toId + " " + targetState + ", а предшественник "
                            + fromId + " ещё не выполнен"
            );
        }
    }

    private Optional<TaskDependency> findDependency(long fromId, long toId) {
        return dependencyRepository.find(fromId, toId);
    }

    public void removeDependency(long fromId, long toId) {
        requireDependencyRepository();
        if (findDependency(fromId, toId).isEmpty()) {
            throw new ValidationException("Зависимость не найдена: " + fromId + " -> " + toId);
        }
        dependencyRepository.remove(fromId, toId);
        deleteManualRoute(ArrowRouteRepository.KIND_DEPENDENCY, fromId, toId);
        log.info("Удалена зависимость {} -> {}", fromId, toId);
    }

    public List<TaskDependency> findAllDependencies() {
        requireDependencyRepository();
        return dependencyRepository.findAll();
    }

    private void deleteArrowRoutesForTask(long taskId) {
        if (layoutRepository instanceof ArrowRouteRepository arrowRoutes) {
            arrowRoutes.deleteArrowRoutesForTask(taskId);
        }
    }

    private void deleteManualRoute(String kind, long fromId, long toId) {
        if (layoutRepository instanceof ArrowRouteRepository arrowRoutes) {
            arrowRoutes.deleteArrowRoutesForLink(kind, fromId, toId);
        }
    }

    private void requireDependencyRepository() {
        if (dependencyRepository == null || graphService == null) {
            throw new IllegalStateException("DependencyRepository не настроен для TaskService");
        }
    }
}
