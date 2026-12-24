package app.service;

import app.exception.ValidationException;
import app.model.Task;
import app.model.TaskTag;

import java.time.LocalDateTime;
import java.util.regex.Pattern;

public final class TaskValidator {

    private static final int MAX_NAME_LENGTH = 200;
    private static final int MAX_TAG_NAME_LENGTH = 50;
    private static final int MIN_PRIORITY = 0;
    private static final int MAX_PRIORITY = 10;
    private static final Pattern COLOR_HEX_PATTERN = Pattern.compile("^#[0-9A-Fa-f]{6}$");
    private static final System.Logger LOG = System.getLogger(TaskValidator.class.getName());

    private TaskValidator() {
    }

    public static void validate(Task task) {
        if (task == null) {
            throw new ValidationException("Задача не может быть null");
        }

        String name = task.getName();
        if (name == null || name.isBlank()) {
            throw new ValidationException("Название задачи не может быть пустым");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new ValidationException("Название задачи не должно превышать " + MAX_NAME_LENGTH + " символов");
        }

        if (task.getDescription() == null) {
            throw new ValidationException("Описание задачи не может быть null");
        }

        if (task.getTag() == null) {
            throw new ValidationException("Тег задачи не может быть null");
        }
        validateTag(task.getTag());

        int priority = task.getPriority();
        if (priority < MIN_PRIORITY || priority > MAX_PRIORITY) {
            throw new ValidationException(
                    "Приоритет задачи должен быть в диапазоне " + MIN_PRIORITY + ".." + MAX_PRIORITY
                            + ", получено: " + priority
            );
        }

        LocalDateTime targetTime = task.getTargetTime();
        if (targetTime != null && task.getCreatedAt() != null && targetTime.isBefore(task.getCreatedAt())) {
            LOG.log(System.Logger.Level.WARNING,
                    "Срок выполнения задачи " + task.getId() + " (" + targetTime
                            + ") раньше даты её создания (" + task.getCreatedAt() + ")");
        }
    }

    public static void validateTag(TaskTag tag) {
        if (tag == null) {
            throw new ValidationException("Тег не может быть null");
        }

        String name = tag.getName();
        if (name == null || name.isBlank()) {
            throw new ValidationException("Название тега не может быть пустым");
        }
        if (name.length() > MAX_TAG_NAME_LENGTH) {
            throw new ValidationException(
                    "Название тега не должно превышать " + MAX_TAG_NAME_LENGTH + " символов"
            );
        }

        String colorHex = tag.getColorHex();
        if (colorHex == null || !COLOR_HEX_PATTERN.matcher(colorHex).matches()) {
            throw new ValidationException(
                    "Цвет тега должен соответствовать формату #RRGGBB, получено: " + colorHex
            );
        }
    }
}
