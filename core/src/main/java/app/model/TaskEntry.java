package app.model;

/**
 * Визуальная входная линия от заголовка родительской задачи к одной из её
 * непосредственных подзадач. Не является блокирующей зависимостью.
 */
public record TaskEntry(long parentId, long taskId) {
}
