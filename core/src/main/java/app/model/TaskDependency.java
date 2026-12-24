package app.model;

public record TaskDependency(long fromId, long toId, DependencyKind kind) {

    public TaskDependency {
        kind = kind == null ? DependencyKind.REQUIRED : kind;
    }

    public TaskDependency(long fromId, long toId) {
        this(fromId, toId, DependencyKind.REQUIRED);
    }

    public boolean required() {
        return kind == DependencyKind.REQUIRED;
    }

    public boolean optional() {
        return kind == DependencyKind.OPTIONAL;
    }

    public boolean alternative() {
        return kind == DependencyKind.ALTERNATIVE;
    }

    /** Блокирует ли связь цель до выполнения предшественника (И или ИЛИ-группа). */
    public boolean blocking() {
        return kind.blocking();
    }
}
