package app.service;

import app.exception.ValidationException;
import app.model.Task;
import app.model.TaskDependency;
import app.model.TaskStatus;
import app.repository.DependencyRepository;
import app.repository.TaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class GraphService {

    private static final Logger log = LoggerFactory.getLogger(GraphService.class);

    private final TaskRepository taskRepository;
    private final DependencyRepository dependencyRepository;

    public GraphService(TaskRepository taskRepository, DependencyRepository dependencyRepository) {
        this.taskRepository = taskRepository;
        this.dependencyRepository = dependencyRepository;
    }

    /**
     * Проверяет, создаст ли ребро fromId -> toId цикл.
     * Цикл возникает, если существует путь toId -> ... -> fromId.
     */
    public boolean wouldCreateCycle(long fromId, long toId) {
        if (fromId == toId) {
            return true;
        }
        Set<Long> visited = new HashSet<>();
        Deque<Long> stack = new ArrayDeque<>();
        stack.push(toId);
        while (!stack.isEmpty()) {
            long current = stack.pop();
            if (!visited.add(current)) {
                continue;
            }
            if (current == fromId) {
                return true;
            }
            for (Long successor : dependencyRepository.findSuccessors(current)) {
                if (!visited.contains(successor)) {
                    stack.push(successor);
                }
            }
        }
        return false;
    }

    /**
     * Топологическая сортировка алгоритмом Кана.
     * Среди узлов с нулевой входящей степенью всегда выбирается минимальный id.
     */
    public List<Long> topologicalOrder() {
        List<Task> tasks = taskRepository.findAll();
        Map<Long, Integer> indegree = new HashMap<>();
        Map<Long, List<Long>> successors = new HashMap<>();
        for (Task task : tasks) {
            indegree.put(task.getId(), 0);
            successors.put(task.getId(), new ArrayList<>());
        }

        for (TaskDependency dependency : dependencyRepository.findAll()) {
            if (!indegree.containsKey(dependency.fromId()) || !indegree.containsKey(dependency.toId())) {
                continue;
            }
            successors.get(dependency.fromId()).add(dependency.toId());
            indegree.merge(dependency.toId(), 1, Integer::sum);
        }

        PriorityQueue<Long> queue = new PriorityQueue<>();
        for (Map.Entry<Long, Integer> entry : indegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.add(entry.getKey());
            }
        }

        List<Long> order = new ArrayList<>(tasks.size());
        while (!queue.isEmpty()) {
            Long current = queue.poll();
            order.add(current);
            for (Long successor : successors.get(current)) {
                int remaining = indegree.merge(successor, -1, Integer::sum);
                if (remaining == 0) {
                    queue.add(successor);
                }
            }
        }

        if (order.size() != tasks.size()) {
            log.warn("Обнаружен цикл в графе задач: обработано {} из {}", order.size(), tasks.size());
            throw new ValidationException("Граф задач содержит цикл, топологическая сортировка невозможна");
        }
        return order;
    }

    /**
     * Задачи в статусе TODO, которые действительно можно выполнять:
     * все обязательные предшественники выполнены (с учётом их вложенных подзадач),
     * для альтернативной группы выполнен хотя бы один путь, а сама задача не является
     * незавершённой родительской «оболочкой» с незакрытыми подзадачами.
     * Сортировка: priority desc, targetTime asc (null в конец), id asc.
     */
    public List<Task> getReadyTasks() {
        State state = loadState();
        List<Task> ready = new ArrayList<>();
        for (Task task : state.byId.values()) {
            if (task.getStatus() != TaskStatus.TODO) {
                continue;
            }
            if (state.blocked(task.getId())) {
                continue;
            }
            List<Task> children = state.children.getOrDefault(task.getId(), List.of());
            if (!children.isEmpty() && children.stream().anyMatch(child -> !state.effectiveDone(child.getId()))) {
                // Родительская задача завершается автоматически, когда закрыты все подзадачи.
                continue;
            }
            ready.add(task);
        }

        ready.sort(Comparator
                .comparingInt(Task::getPriority).reversed()
                .thenComparing(Task::getTargetTime, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Task::getId));
        return ready;
    }

    /**
     * Задачи не в статусах DONE/CANCELLED, у которых есть невыполненные блокирующие
     * предшественники (обязательные или ни одного выполненного альтернативного).
     */
    public List<Task> getBlockedTasks() {
        State state = loadState();
        List<Task> blocked = new ArrayList<>();
        for (Task task : state.byId.values()) {
            if (state.blocked(task.getId())) {
                blocked.add(task);
            }
        }
        return blocked;
    }

    /**
     * Заблокирована ли задача: она не DONE/CANCELLED и её блокируют предшественники
     * (включая блокирующих предшественников родителей для подзадач).
     */
    public boolean isBlocked(long taskId) {
        if (!taskRepository.findById(taskId).isPresent()) {
            throw new ValidationException("Задача не найдена: " + taskId);
        }
        return loadState().blocked(taskId);
    }

    /** Идентификаторы задач, которые считаются выполненными с учётом вложенных подзадач. */
    public Set<Long> getCompletedTaskIds() {
        State state = loadState();
        Set<Long> completed = new LinkedHashSet<>();
        for (Long taskId : state.byId.keySet()) {
            if (state.effectiveDone(taskId)) {
                completed.add(taskId);
            }
        }
        return completed;
    }

    /**
     * Задача выполнена эффективно: статус DONE и все вложенные подзадачи (рекурсивно)
     * тоже выполнены. Родительская задача с незакрытыми подзадачами не считается
     * завершённой для следующих задач на материнском уровне.
     */
    public boolean isEffectivelyDone(long taskId) {
        return loadState().effectiveDone(taskId);
    }

    public List<Long> getPredecessors(long taskId) {
        return dependencyRepository.findPredecessors(taskId);
    }

    public List<Long> getSuccessors(long taskId) {
        return dependencyRepository.findSuccessors(taskId);
    }

    /**
     * Незавершённые блокирующие предшественники задачи с учётом её собственных
     * зависимостей и зависимостей родителей. Используется для понятных ошибок
     * при попытке начать/выполнить задачу.
     */
    public List<Long> findIncompletePredecessors(long taskId) {
        MissingRequirement missing = loadState().missingRequirement(taskId);
        LinkedHashSet<Long> result = new LinkedHashSet<>(missing.required());
        for (List<Long> group : missing.alternativeGroups()) {
            result.addAll(group);
        }
        return List.copyOf(result);
    }

    /**
     * Человекочитаемое описание невыполненного условия перехода: какие обязательные
     * предшественники ещё не выполнены и в каких ИЛИ-группах нет ни одного выполненного.
     */
    public String describeIncompletePredecessors(long taskId) {
        MissingRequirement missing = loadState().missingRequirement(taskId);
        List<String> parts = new ArrayList<>();
        if (!missing.required().isEmpty()) {
            parts.add("выполните предшественников " + missing.required());
        }
        for (List<Long> group : missing.alternativeGroups()) {
            parts.add("выполните хотя бы одного из альтернативных предшественников " + group);
        }
        return String.join("; ", parts);
    }

    /** Есть ли среди предков отменённая задача (тогда подзадачи тоже недоступны). */
    public boolean hasCancelledAncestor(long taskId) {
        State state = loadState();
        Task current = state.byId.get(taskId);
        Set<Long> visited = new HashSet<>();
        while (current != null && current.getParentId() != null && visited.add(current.getId())) {
            Task parent = state.byId.get(current.getParentId());
            if (parent == null) {
                break;
            }
            if (parent.getStatus() == TaskStatus.CANCELLED) {
                return true;
            }
            current = parent;
        }
        return false;
    }

    /** Прямые подзадачи, которые ещё не выполнены эффективно. */
    public List<Long> findIncompleteChildren(long parentId) {
        State state = loadState();
        List<Long> result = new ArrayList<>();
        for (Task child : state.children.getOrDefault(parentId, List.of())) {
            if (!state.effectiveDone(child.getId())) {
                result.add(child.getId());
            }
        }
        return result;
    }

    /**
     * Уже выполненные задачи, для которых откат перечисленных задач нарушит
     * блокирующие зависимости. Для REQUIRED-связи достаточно самого факта,
     * для ALTERNATIVE — только если после отката не останется другого
     * выполненного альтернативного предшественника.
     */
    public List<Long> findDoneDependentsAffectedByRevert(Set<Long> revertingIds) {
        if (revertingIds.isEmpty()) {
            return List.of();
        }
        State state = loadState();
        LinkedHashSet<Long> result = new LinkedHashSet<>();
        for (TaskDependency edge : state.dependencies) {
            if (edge.optional()
                    || !revertingIds.contains(edge.fromId())
                    || revertingIds.contains(edge.toId())
                    || !state.effectiveDone(edge.toId())) {
                continue;
            }
            if (edge.required()) {
                result.add(edge.toId());
                continue;
            }
            boolean anotherAlternativeDone = false;
            for (TaskDependency other : state.incoming.getOrDefault(edge.toId(), List.of())) {
                if (other.alternative()
                        && other.fromId() != edge.fromId()
                        && !revertingIds.contains(other.fromId())
                        && state.effectiveDone(other.fromId())) {
                    anotherAlternativeDone = true;
                    break;
                }
            }
            if (!anotherAlternativeDone) {
                result.add(edge.toId());
            }
        }
        return List.copyOf(result);
    }

    private State loadState() {
        List<Task> tasks = taskRepository.findAll();
        Map<Long, Task> byId = new LinkedHashMap<>();
        Map<Long, List<Task>> children = new HashMap<>();
        for (Task task : tasks) {
            byId.put(task.getId(), task);
        }
        for (Task task : tasks) {
            if (task.getParentId() != null && byId.containsKey(task.getParentId())) {
                children.computeIfAbsent(task.getParentId(), key -> new ArrayList<>()).add(task);
            }
        }
        List<TaskDependency> dependencies = dependencyRepository.findAll();
        Map<Long, List<TaskDependency>> incoming = new HashMap<>();
        for (TaskDependency dependency : dependencies) {
            incoming.computeIfAbsent(dependency.toId(), key -> new ArrayList<>()).add(dependency);
        }
        return new State(byId, children, dependencies, incoming);
    }

    private record MissingRequirement(List<Long> required, List<List<Long>> alternativeGroups) {
    }

    private static final class State {
        final Map<Long, Task> byId;
        final Map<Long, List<Task>> children;
        final List<TaskDependency> dependencies;
        final Map<Long, List<TaskDependency>> incoming;
        final Map<Long, Boolean> doneCache = new HashMap<>();
        final Map<Long, Boolean> blockedCache = new HashMap<>();
        final Set<Long> doneVisiting = new HashSet<>();
        final Set<Long> blockedVisiting = new HashSet<>();

        State(
                Map<Long, Task> byId,
                Map<Long, List<Task>> children,
                List<TaskDependency> dependencies,
                Map<Long, List<TaskDependency>> incoming
        ) {
            this.byId = byId;
            this.children = children;
            this.dependencies = dependencies;
            this.incoming = incoming;
        }

        boolean effectiveDone(long taskId) {
            Boolean cached = doneCache.get(taskId);
            if (cached != null) {
                return cached;
            }
            Task task = byId.get(taskId);
            if (task == null) {
                return false;
            }
            if (!doneVisiting.add(taskId)) {
                return false;
            }
            boolean done = task.getStatus() == TaskStatus.DONE;
            if (done) {
                for (Task child : children.getOrDefault(taskId, List.of())) {
                    if (!effectiveDone(child.getId())) {
                        done = false;
                        break;
                    }
                }
            }
            doneVisiting.remove(taskId);
            doneCache.put(taskId, done);
            return done;
        }

        MissingRequirement missingRequirement(long taskId) {
            List<Long> required = new ArrayList<>();
            List<List<Long>> alternativeGroups = new ArrayList<>();
            Set<Long> visited = new HashSet<>();
            Long currentId = taskId;
            while (currentId != null && visited.add(currentId)) {
                Task current = byId.get(currentId);
                if (current == null) {
                    break;
                }
                List<Long> group = new ArrayList<>();
                for (TaskDependency edge : incoming.getOrDefault(currentId, List.of())) {
                    if (edge.required()) {
                        if (!effectiveDone(edge.fromId())) {
                            required.add(edge.fromId());
                        }
                    } else if (edge.alternative()) {
                        group.add(edge.fromId());
                    }
                }
                if (!group.isEmpty() && group.stream().noneMatch(this::effectiveDone)) {
                    alternativeGroups.add(List.copyOf(group));
                }
                currentId = current.getParentId();
            }
            return new MissingRequirement(List.copyOf(required), List.copyOf(alternativeGroups));
        }

        boolean incomingSatisfied(long taskId) {
            MissingRequirement missing = missingRequirement(taskId);
            return missing.required().isEmpty() && missing.alternativeGroups().isEmpty();
        }

        boolean blocked(long taskId) {
            Boolean cached = blockedCache.get(taskId);
            if (cached != null) {
                return cached;
            }
            Task task = byId.get(taskId);
            if (task == null || task.getStatus() == TaskStatus.DONE
                    || task.getStatus() == TaskStatus.CANCELLED) {
                return false;
            }
            if (!blockedVisiting.add(taskId)) {
                return false;
            }
            boolean blocked = !incomingSatisfied(taskId);
            if (!blocked && task.getParentId() != null) {
                Task parent = byId.get(task.getParentId());
                if (parent != null) {
                    blocked = parent.getStatus() == TaskStatus.CANCELLED || blocked(parent.getId());
                }
            }
            blockedVisiting.remove(taskId);
            blockedCache.put(taskId, blocked);
            return blocked;
        }
    }
}
