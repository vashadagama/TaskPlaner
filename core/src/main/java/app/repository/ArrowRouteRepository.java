package app.repository;

import app.model.ArrowRoute;
import app.model.ArrowRoutePoint;

import java.util.List;

/**
 * Хранилище ручных маршрутов стрелок. Маршрут привязан к конкретной связи
 * (зависимости или входной линии) и хранится как последовательность смещений
 * промежуточных точек относительно начала стрелки.
 */
public interface ArrowRouteRepository {

    String KIND_DEPENDENCY = "DEPENDENCY";
    String KIND_ENTRY = "ENTRY";

    List<ArrowRoute> findAllArrowRoutes();

    void replaceArrowRoute(String linkKind, long anchorTaskId, long fromTaskId, long toTaskId,
                           List<ArrowRoutePoint> points);

    void deleteArrowRoute(String linkKind, long anchorTaskId, long fromTaskId, long toTaskId);

    void deleteArrowRoutesForLink(String linkKind, long fromTaskId, long toTaskId);

    void deleteArrowRoutesForTask(long taskId);

    void clearArrowRoutes();
}
