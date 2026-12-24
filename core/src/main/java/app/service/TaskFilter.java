package app.service;

import app.model.Task;
import app.model.TaskStatus;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;
import java.util.function.Predicate;

public final class TaskFilter implements Predicate<Task> {

    public enum Due {
        ANY,
        OVERDUE,
        TODAY,
        THIS_WEEK,
        NO_DEADLINE
    }

    private final TaskStatus status;
    private final String tagName;
    private final Due due;
    private final String search;

    public TaskFilter(TaskStatus status, String tagName, Due due, String search) {
        this.status = status;
        this.tagName = (tagName == null || tagName.isBlank()) ? null : tagName.trim();
        this.due = due != null ? due : Due.ANY;
        this.search = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
    }

    public static TaskFilter all() {
        return new TaskFilter(null, null, Due.ANY, "");
    }

    public TaskStatus getStatus() {
        return status;
    }

    public String getTagName() {
        return tagName;
    }

    public Due getDue() {
        return due;
    }

    public String getSearch() {
        return search;
    }

    @Override
    public boolean test(Task task) {
        return matches(task, LocalDateTime.now());
    }

    public boolean matches(Task task, LocalDateTime now) {
        if (task == null) {
            return false;
        }
        if (status != null && task.getStatus() != status) {
            return false;
        }
        if (tagName != null) {
            if (task.getTag() == null || task.getTag().getName() == null
                    || !tagName.equalsIgnoreCase(task.getTag().getName())) {
                return false;
            }
        }
        if (!search.isEmpty()) {
            String name = task.getName();
            if (name == null || !name.toLowerCase(Locale.ROOT).contains(search)) {
                return false;
            }
        }
        return matchesDue(task, now);
    }

    private boolean matchesDue(Task task, LocalDateTime now) {
        LocalDateTime target = task.getTargetTime();
        return switch (due) {
            case ANY -> true;
            case NO_DEADLINE -> target == null;
            case TODAY -> target != null && target.toLocalDate().equals(now.toLocalDate());
            case OVERDUE -> target != null
                    && target.isBefore(now)
                    && task.getStatus() != TaskStatus.DONE
                    && task.getStatus() != TaskStatus.CANCELLED;
            case THIS_WEEK -> {
                if (target == null) {
                    yield false;
                }
                LocalDate today = now.toLocalDate();
                LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                LocalDate weekEnd = weekStart.plusDays(6);
                LocalDate targetDate = target.toLocalDate();
                yield !targetDate.isBefore(weekStart) && !targetDate.isAfter(weekEnd);
            }
        };
    }
}
