package app.service;

import app.exception.ValidationException;
import app.model.Task;
import app.model.TaskStatus;
import app.model.TaskTag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TaskValidatorTest {

    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 1, 1, 10, 0);
    private static final TaskTag VALID_TAG = new TaskTag("Работа", "#3B82F6");

    @Test
    void validTaskPassesValidation() {
        Task task = task("Проверить сборку", "Описание", VALID_TAG, 5, CREATED.plusDays(1));
        assertDoesNotThrow(() -> TaskValidator.validate(task));
    }

    @Test
    void nullNameIsRejected() {
        Task task = task(null, "Описание", VALID_TAG, 5, CREATED.plusDays(1));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(task));
    }

    @Test
    void emptyOrBlankNameIsRejected() {
        Task empty = task("", "Описание", VALID_TAG, 5, CREATED.plusDays(1));
        Task blank = task("   ", "Описание", VALID_TAG, 5, CREATED.plusDays(1));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(empty));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(blank));
    }

    @Test
    void nameLengthBoundaryIsChecked() {
        Task maxLength = task("a".repeat(200), "Описание", VALID_TAG, 5, CREATED.plusDays(1));
        Task tooLong = task("a".repeat(201), "Описание", VALID_TAG, 5, CREATED.plusDays(1));
        assertDoesNotThrow(() -> TaskValidator.validate(maxLength));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(tooLong));
    }

    @Test
    void nullDescriptionIsRejectedButEmptyIsAllowed() {
        Task nullDescription = task("Задача", null, VALID_TAG, 5, CREATED.plusDays(1));
        Task emptyDescription = task("Задача", "", VALID_TAG, 5, CREATED.plusDays(1));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(nullDescription));
        assertDoesNotThrow(() -> TaskValidator.validate(emptyDescription));
    }

    @Test
    void nullTagIsRejected() {
        Task task = task("Задача", "Описание", null, 5, CREATED.plusDays(1));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(task));
    }

    @Test
    void invalidTagColorIsRejected() {
        Task withoutHash = task("Задача", "Описание", new TaskTag("Работа", "3B82F6"), 5, CREATED.plusDays(1));
        Task tooShort = task("Задача", "Описание", new TaskTag("Работа", "#3B82F"), 5, CREATED.plusDays(1));
        Task badSymbols = task("Задача", "Описание", new TaskTag("Работа", "#GGGGGG"), 5, CREATED.plusDays(1));
        Task nullColor = task("Задача", "Описание", new TaskTag("Работа", null), 5, CREATED.plusDays(1));

        assertThrows(ValidationException.class, () -> TaskValidator.validate(withoutHash));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(tooShort));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(badSymbols));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(nullColor));
    }

    @Test
    void validTagColorsInDifferentCasesAreAccepted() {
        assertDoesNotThrow(() -> TaskValidator.validateTag(new TaskTag("Работа", "#3b82f6")));
        assertDoesNotThrow(() -> TaskValidator.validateTag(new TaskTag("Работа", "#ABCDEF")));
    }

    @Test
    void emptyTagNameIsRejected() {
        assertThrows(ValidationException.class, () -> TaskValidator.validateTag(new TaskTag(null, "#3B82F6")));
        assertThrows(ValidationException.class, () -> TaskValidator.validateTag(new TaskTag("  ", "#3B82F6")));
    }

    @Test
    void tagNameLengthBoundaryIsChecked() {
        assertDoesNotThrow(() -> TaskValidator.validateTag(new TaskTag("т".repeat(50), "#3B82F6")));
        assertThrows(ValidationException.class,
                () -> TaskValidator.validateTag(new TaskTag("т".repeat(51), "#3B82F6")));
    }

    @Test
    void negativePriorityIsRejected() {
        Task task = task("Задача", "Описание", VALID_TAG, -1, CREATED.plusDays(1));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(task));
    }

    @Test
    void priorityBoundariesAreChecked() {
        Task min = task("Задача", "Описание", VALID_TAG, 0, CREATED.plusDays(1));
        Task max = task("Задача", "Описание", VALID_TAG, 10, CREATED.plusDays(1));
        Task aboveMax = task("Задача", "Описание", VALID_TAG, 11, CREATED.plusDays(1));

        assertDoesNotThrow(() -> TaskValidator.validate(min));
        assertDoesNotThrow(() -> TaskValidator.validate(max));
        assertThrows(ValidationException.class, () -> TaskValidator.validate(aboveMax));
    }

    @Test
    void targetTimeMayBeNull() {
        Task task = task("Задача", "Описание", VALID_TAG, 5, null);
        assertDoesNotThrow(() -> TaskValidator.validate(task));
    }

    @Test
    void targetTimeEarlierThanCreatedAtIsOnlyWarning() {
        Task task = task("Задача", "Описание", VALID_TAG, 5, CREATED.minusDays(1));
        assertDoesNotThrow(() -> TaskValidator.validate(task));
    }

    private static Task task(
            String name,
            String description,
            TaskTag tag,
            int priority,
            LocalDateTime targetTime
    ) {
        return new Task(1L, name, description, tag, TaskStatus.TODO, priority, targetTime, CREATED);
    }
}
