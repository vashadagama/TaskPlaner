package app.repository;

import app.model.TaskPosition;

import java.util.List;
import java.util.Optional;

public interface LayoutRepository {
    void savePosition(long taskId, double x, double y);

    Optional<TaskPosition> findPosition(long taskId);

    List<TaskPosition> findAll();

    void deletePosition(long taskId);
}
