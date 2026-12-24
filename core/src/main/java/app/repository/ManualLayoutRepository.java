package app.repository;

import app.model.TaskPosition;

import java.util.List;

/**
 * Ручные позиции задач, заданные перетаскиванием на холсте.
 * Хранятся отдельно от автоматических позиций {@link LayoutRepository},
 * чтобы кнопка «РАЗЛОЖИТЬ» могла сбросить только ручные смещения.
 */
public interface ManualLayoutRepository {

    void saveManualPosition(long taskId, double x, double y);

    List<TaskPosition> findAllManualPositions();

    void deleteManualPosition(long taskId);

    void clearManualPositions();
}
