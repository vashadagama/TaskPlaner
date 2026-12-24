package app.model;

import app.instruments.TaskIdGenerator;
import java.time.LocalDateTime;

public class Task {

    private final Long id;
    private String name;
    private String description;
    private TaskTag tag;
    private Boolean done;
    private LocalDateTime targetTime;

    public Task(String name, String description, TaskTag tag, LocalDateTime targetTime) {
        this(
                TaskIdGenerator.nextId(),
                name,
                description,
                tag,
                Boolean.FALSE,
                targetTime
        );
    }

    public Task(Long id, String name, String description, TaskTag tag, Boolean done, LocalDateTime targetTime) {
        this.id = id;
        this.name = name;
        this.description = description == null ? " " : description;
        this.tag = tag;
        this.done = done != null ? done : Boolean.FALSE;
        this.targetTime = targetTime;
    }

    public Long getId() { return id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public TaskTag getTag() { return tag; }
    public void setTag(TaskTag tag) { this.tag = tag; }

    public Boolean getDone() { return done; }
    public void setDone(Boolean done) { this.done = done; }

    public LocalDateTime getTargetTime() { return targetTime; }
    public void setTargetTime(LocalDateTime targetTime) { this.targetTime = targetTime; }
}
