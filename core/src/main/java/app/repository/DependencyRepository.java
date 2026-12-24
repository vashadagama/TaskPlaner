package app.repository;

import app.model.DependencyKind;
import app.model.TaskDependency;

import java.util.List;
import java.util.Optional;

public interface DependencyRepository {
    void add(long fromId, long toId, DependencyKind kind);

    default void add(long fromId, long toId) {
        add(fromId, toId, DependencyKind.REQUIRED);
    }

    void updateKind(long fromId, long toId, DependencyKind kind);

    void remove(long fromId, long toId);

    void removeAllForTask(long taskId);

    List<TaskDependency> findAll();

    default Optional<TaskDependency> find(long fromId, long toId) {
        return findAll().stream()
                .filter(edge -> edge.fromId() == fromId && edge.toId() == toId)
                .findFirst();
    }

    List<Long> findPredecessors(long taskId);

    List<Long> findSuccessors(long taskId);

    /**
     * Обязательные предшественники, которые реально блокируют задачу.
     */
    default List<Long> findRequiredPredecessors(long taskId) {
        return findPredecessors(taskId);
    }

    /**
     * Обязательные последователи, которые зависят от выполнения задачи.
     */
    default List<Long> findRequiredSuccessors(long taskId) {
        return findSuccessors(taskId);
    }
}
