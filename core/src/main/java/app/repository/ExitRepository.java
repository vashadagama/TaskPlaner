package app.repository;

import java.util.List;

/**
 * Хранилище явных стрелок выхода из подгруппы (к нижнему краю экрана).
 * Задача с такой стрелкой завершает родительскую группу, когда сама становится выполненной.
 */
public interface ExitRepository {

    void add(long taskId);

    void remove(long taskId);

    void removeAllForTask(long taskId);

    List<Long> findAllTaskIds();

    default boolean exists(long taskId) {
        return findAllTaskIds().contains(taskId);
    }
}
