package app.model;

import java.util.Objects;

/**
 * Дерево жизни на бесконечном холсте. Основное дерево помечено main и не может быть удалено.
 * Координаты x/y задают положение светящегося узла «НАЧАЛО» в мировых координатах.
 */
public record TaskTree(Long id, String name, boolean main, double x, double y) {

    public static final String MAIN_NAME = "НАЧАЛО";

    public TaskTree {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
    }

    public TaskTree withName(String newName) {
        return new TaskTree(id, newName, main, x, y);
    }

    public TaskTree withPosition(double newX, double newY) {
        return new TaskTree(id, name, main, newX, newY);
    }
}
