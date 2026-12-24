package app.model;

import java.util.Objects;

public class TaskTag {
    private String name;
    private String colorHex;

    public TaskTag(String name, String colorHex) {
        this.name = name;
        this.colorHex = colorHex;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getColorHex() {
        return colorHex;
    }

    public void setColorHex(String colorHex) {
        this.colorHex = colorHex;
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
