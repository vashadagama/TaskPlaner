package app.model;

import app.instruments.TaskIdGenerator;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskTest {

    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 1, 1, 11, 0);
    private static final LocalDateTime TARGET = LocalDateTime.of(2026, 1, 5, 9, 0);
    private static final TaskTag TAG = new TaskTag("Работа", "#3B82F6");

    @Test
    void newTaskHasExpectedDefaults() {
        Task task = new Task("Задача", "", TAG, 0, TARGET);

        assertEquals(TaskStatus.TODO, task.getStatus());
        assertEquals(0, task.getPriority());
        assertFalse(task.isDone());
        assertNotNull(task.getId());
        assertNotNull(task.getUpdatedAt());
        assertNotNull(task.getCreatedAt());
    }

    @Test
    void createdAtIsExtractedFromId() {
        long id = TaskIdGenerator.nextId();
        Task task = new Task(id, "Задача", "", TAG, TaskStatus.TODO, 5, TARGET, UPDATED);

        LocalDateTime expected = LocalDateTime.ofInstant(
                TaskIdGenerator.extractCreatedAt(id),
                ZoneId.systemDefault()
        );
        assertEquals(expected, task.getCreatedAt());
    }

    @Test
    void isDoneDependsOnStatus() {
        Task task = task(TaskStatus.DONE);
        assertTrue(task.isDone());

        task.setStatus(TaskStatus.IN_PROGRESS);
        assertFalse(task.isDone());

        task.setStatus(TaskStatus.CANCELLED);
        assertFalse(task.isDone());
    }

    @Test
    void equalTasksHaveSameHashCode() {
        Task first = task(TaskStatus.TODO);
        Task second = task(TaskStatus.TODO);

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void tasksWithDifferentFieldsAreNotEqual() {
        Task base = task(TaskStatus.TODO);

        assertNotEquals(base, newTaskWith(99L, base.getName(), base.getDescription(), base.getTag(),
                base.getStatus(), base.getPriority(), base.getTargetTime(), base.getUpdatedAt()));
        assertNotEquals(base, newTaskWith(base.getId(), "Другое имя", base.getDescription(), base.getTag(),
                base.getStatus(), base.getPriority(), base.getTargetTime(), base.getUpdatedAt()));
        assertNotEquals(base, newTaskWith(base.getId(), base.getName(), "Другое описание", base.getTag(),
                base.getStatus(), base.getPriority(), base.getTargetTime(), base.getUpdatedAt()));
        assertNotEquals(base, newTaskWith(base.getId(), base.getName(), base.getDescription(), new TaskTag("Дом", "#3B82F6"),
                base.getStatus(), base.getPriority(), base.getTargetTime(), base.getUpdatedAt()));
        assertNotEquals(base, newTaskWith(base.getId(), base.getName(), base.getDescription(), base.getTag(),
                TaskStatus.IN_PROGRESS, base.getPriority(), base.getTargetTime(), base.getUpdatedAt()));
        assertNotEquals(base, newTaskWith(base.getId(), base.getName(), base.getDescription(), base.getTag(),
                base.getStatus(), 9, base.getTargetTime(), base.getUpdatedAt()));
        assertNotEquals(base, newTaskWith(base.getId(), base.getName(), base.getDescription(), base.getTag(),
                base.getStatus(), base.getPriority(), TARGET.plusDays(1), base.getUpdatedAt()));
        assertNotEquals(base, newTaskWith(base.getId(), base.getName(), base.getDescription(), base.getTag(),
                base.getStatus(), base.getPriority(), base.getTargetTime(), UPDATED.plusHours(1)));
    }

    @Test
    void toStringContainsMainFields() {
        String text = task(TaskStatus.TODO).toString();
        assertTrue(text.contains("id=42"));
        assertTrue(text.contains("name='Задача'"));
        assertTrue(text.contains("status=TODO"));
    }

    @Test
    void taskTagEqualityUsesNameAndColor() {
        TaskTag first = new TaskTag("Работа", "#3B82F6");
        TaskTag same = new TaskTag("Работа", "#3B82F6");
        TaskTag otherColor = new TaskTag("Работа", "#000000");
        TaskTag otherName = new TaskTag("Дом", "#3B82F6");

        assertEquals(first, same);
        assertEquals(first.hashCode(), same.hashCode());
        assertNotEquals(first, otherColor);
        assertNotEquals(first, otherName);
    }

    private static Task task(TaskStatus status) {
        return new Task(42L, "Задача", "Описание", TAG, status, 5, TARGET, UPDATED);
    }

    private static Task newTaskWith(
            Long id,
            String name,
            String description,
            TaskTag tag,
            TaskStatus status,
            int priority,
            LocalDateTime targetTime,
            LocalDateTime updatedAt
    ) {
        return new Task(id, name, description, tag, status, priority, targetTime, updatedAt);
    }
}
