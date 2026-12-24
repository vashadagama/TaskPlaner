package app.model;

import java.util.Objects;

public final class TaskTag {

    private final String name;
    private final String colorHex;

    public TaskTag(String name, String colorHex) {
        this.name = name;
        this.colorHex = colorHex;
    }

    public String getName() {
        return name;
    }

    public String getColorHex() {
        return colorHex;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        TaskTag taskTag = (TaskTag) o;
        return Objects.equals(name, taskTag.name) && Objects.equals(colorHex, taskTag.colorHex);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, colorHex);
    }

    @Override
    public String toString() {
        return "TaskTag{name='" + name + "', colorHex='" + colorHex + "'}";
    }
}
