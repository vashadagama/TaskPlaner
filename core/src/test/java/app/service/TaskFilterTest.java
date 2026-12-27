package app.service;

import app.model.Task;
import app.model.TaskStatus;
import app.model.TaskTag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskFilterTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 24, 12, 0);
    private static final TaskTag WORK = new TaskTag("Работа", "#3B82F6");
    private static final TaskTag HOME = new TaskTag("Дом", "#9ECE6A");

    @Test
    void allFilterMatchesEverything() {
        assertTrue(TaskFilter.all().matches(task(1L, "Задача", TaskStatus.TODO, WORK, null), NOW));
        assertTrue(TaskFilter.all().matches(task(2L, "Другая", TaskStatus.DONE, HOME, NOW.minusDays(1)), NOW));
    }

    @Test
    void filtersByStatusTagAndCaseInsensitiveSearch() {
        Task todoWork = task(1L, "Проверить SQLite", TaskStatus.TODO, WORK, null);
        Task doneHome = task(2L, "Купить хлеб", TaskStatus.DONE, HOME, null);

        assertTrue(new TaskFilter(TaskStatus.TODO, null, TaskFilter.Due.ANY, "").test(todoWork));
        assertFalse(new TaskFilter(TaskStatus.DONE, null, TaskFilter.Due.ANY, "").test(todoWork));

        assertTrue(new TaskFilter(null, "работа", TaskFilter.Due.ANY, "").matches(todoWork, NOW));
        assertFalse(new TaskFilter(null, "Дом", TaskFilter.Due.ANY, "").matches(todoWork, NOW));

        assertTrue(new TaskFilter(null, null, TaskFilter.Due.ANY, "sqlite").matches(todoWork, NOW));
        assertFalse(new TaskFilter(null, null, TaskFilter.Due.ANY, "sqlite").matches(doneHome, NOW));
    }

    @Test
    void overdueFilterIgnoresDoneAndCancelledTasks() {
        TaskFilter overdue = new TaskFilter(null, null, TaskFilter.Due.OVERDUE, "");

        assertTrue(overdue.matches(task(1L, "Просрочена", TaskStatus.TODO, WORK, NOW.minusMinutes(1)), NOW));
        assertFalse(overdue.matches(task(2L, "Ровно сейчас", TaskStatus.TODO, WORK, NOW), NOW));
        assertFalse(overdue.matches(task(3L, "Без срока", TaskStatus.TODO, WORK, null), NOW));
        assertFalse(overdue.matches(task(4L, "Выполнена", TaskStatus.DONE, WORK, NOW.minusDays(1)), NOW));
        assertFalse(overdue.matches(task(5L, "Отменена", TaskStatus.CANCELLED, WORK, NOW.minusDays(1)), NOW));
    }

    @Test
    void todayAndNoDeadlineFiltersWork() {
        TaskFilter today = new TaskFilter(null, null, TaskFilter.Due.TODAY, "");
        TaskFilter noDeadline = new TaskFilter(null, null, TaskFilter.Due.NO_DEADLINE, "");

        assertTrue(today.matches(task(1L, "Сегодня", TaskStatus.TODO, WORK, NOW.withHour(23)), NOW));
        assertFalse(today.matches(task(2L, "Завтра", TaskStatus.TODO, WORK, NOW.plusDays(1)), NOW));
        assertFalse(today.matches(task(3L, "Без срока", TaskStatus.TODO, WORK, null), NOW));

        assertTrue(noDeadline.matches(task(3L, "Без срока", TaskStatus.TODO, WORK, null), NOW));
        assertFalse(noDeadline.matches(task(1L, "Сегодня", TaskStatus.TODO, WORK, NOW), NOW));
    }

    @Test
    void thisWeekUsesMondayToSundayCalendarWeek() {
        // 2026-12-24 — четверг; неделя с понедельника 21.12 по воскресенье 27.12.
        TaskFilter thisWeek = new TaskFilter(null, null, TaskFilter.Due.THIS_WEEK, "");

        assertTrue(thisWeek.matches(task(1L, "Понедельник", TaskStatus.TODO, WORK,
                LocalDateTime.of(2026, 12, 21, 0, 0)), NOW));
        assertTrue(thisWeek.matches(task(2L, "Воскресенье", TaskStatus.TODO, WORK,
                LocalDateTime.of(2026, 12, 27, 23, 59)), NOW));
        assertFalse(thisWeek.matches(task(3L, "Прошлое воскресенье", TaskStatus.TODO, WORK,
                LocalDateTime.of(2026, 12, 20, 23, 59)), NOW));
        assertFalse(thisWeek.matches(task(4L, "Следующий понедельник", TaskStatus.TODO, WORK,
                LocalDateTime.of(2026, 12, 28, 0, 0)), NOW));
        assertFalse(thisWeek.matches(task(5L, "Без срока", TaskStatus.TODO, WORK, null), NOW));
    }

    private static Task task(
            long id,
            String name,
            TaskStatus status,
            TaskTag tag,
            LocalDateTime targetTime
    ) {
        return new Task(
                id,
                name,
                "",
                tag,
                status,
                5,
                targetTime,
                LocalDateTime.of(2026, 1, 1, 10, 0)
        );
    }
}
