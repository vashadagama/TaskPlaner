package app.repository;

import app.model.TaskEntry;

import java.util.List;

/**
 * Хранилище входных линий от заголовка родителя к подзадачам.
 */
public interface EntryRepository {

    void add(long parentId, long taskId);

    void remove(long parentId, long taskId);

    void removeAllForTask(long taskId);

    List<TaskEntry> findAll();

    default boolean exists(long parentId, long taskId) {
        return findAll().stream()
                .anyMatch(entry -> entry.parentId() == parentId && entry.taskId() == taskId);
    }
}
