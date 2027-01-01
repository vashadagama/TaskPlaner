package app.model;

/**
 * Одна точка ручного маршрута стрелки. Координаты заданы смещением от начала
 * стрелки, поэтому маршрут следует за карточкой-источником при её перемещении.
 */
public record ArrowRoute(
        String linkKind,
        long anchorTaskId,
        long fromTaskId,
        long toTaskId,
        int pointOrder,
        double dx,
        double dy
) {
}
