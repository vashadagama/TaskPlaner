package app.model;

import app.instruments.TaskIdGenerator;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;

public class Task {

    private final Long id;
    private String name;
    private String description;
    private TaskTag tag;
    private TaskStatus status;
    private int priority;
    private LocalDateTime targetTime;
    private LocalDateTime updatedAt;
    private Long parentId;
    private Long treeId;

    public Task(String name, String description, TaskTag tag, int priority, LocalDateTime targetTime) {
        this(name, description, tag, priority, targetTime, null);
    }

    public Task(
            String name,
            String description,
            TaskTag tag,
            int priority,
            LocalDateTime targetTime,
            Long parentId
    ) {
        this(TaskIdGenerator.nextId(), name, description, tag, TaskStatus.TODO,
                priority, targetTime, LocalDateTime.now(), parentId, null);
    }

    public Task(
            Long id,
            String name,
            String description,
            TaskTag tag,
            TaskStatus status,
            int priority,
            LocalDateTime targetTime,
            LocalDateTime updatedAt
    ) {
        this(id, name, description, tag, status, priority, targetTime, updatedAt, null, null);
    }

    public Task(
            Long id,
            String name,
            String description,
            TaskTag tag,
            TaskStatus status,
            int priority,
            LocalDateTime targetTime,
            LocalDateTime updatedAt,
            Long parentId
    ) {
        this(id, name, description, tag, status, priority, targetTime, updatedAt, parentId, null);
    }

    public Task(
            Long id,
            String name,
            String description,
            TaskTag tag,
            TaskStatus status,
            int priority,
            LocalDateTime targetTime,
            LocalDateTime updatedAt,
            Long parentId,
            Long treeId
    ) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.tag = tag;
        this.status = status != null ? status : TaskStatus.TODO;
        this.priority = priority;
        this.targetTime = targetTime;
        this.updatedAt = updatedAt != null ? updatedAt : LocalDateTime.now();
        this.parentId = parentId;
        this.treeId = treeId;
    }


    public Long getId() {
        return id;
    }

    public LocalDateTime getCreatedAt() {
        if (id == null) {
            return null;
        }
        return LocalDateTime.ofInstant(TaskIdGenerator.extractCreatedAt(id), ZoneId.systemDefault());
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
        touch();
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
        touch();
    }

    public TaskTag getTag() {
        return tag;
    }

    public void setTag(TaskTag tag) {
        this.tag = tag;
        touch();
    }

    public TaskStatus getStatus() {
        return status;
    }

    public void setStatus(TaskStatus status) {
        this.status = status;
        touch();
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
        touch();
    }

    public LocalDateTime getTargetTime() {
        return targetTime;
    }

    public void setTargetTime(LocalDateTime targetTime) {
        this.targetTime = targetTime;
        touch();
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Long getParentId() {
        return parentId;
    }

    public void setParentId(Long parentId) {
        this.parentId = parentId;
        touch();
    }

    public Long getTreeId() {
        return treeId;
    }

    public void setTreeId(Long treeId) {
        this.treeId = treeId;
        touch();
    }

    public boolean isSubtask() {
        return parentId != null;
    }

    public boolean isDone() {
        return status == TaskStatus.DONE;
    }

    private void touch() {
        this.updatedAt = LocalDateTime.now();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Task task = (Task) o;
        return priority == task.priority
                && Objects.equals(id, task.id)
                && Objects.equals(name, task.name)
                && Objects.equals(description, task.description)
                && Objects.equals(tag, task.tag)
                && status == task.status
                && Objects.equals(targetTime, task.targetTime)
                && Objects.equals(updatedAt, task.updatedAt)
                && Objects.equals(parentId, task.parentId)
                && Objects.equals(treeId, task.treeId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, description, tag, status, priority, targetTime, updatedAt, parentId, treeId);
    }

    @Override
    public String toString() {
        return "Task{" +
                "id=" + id +
                ", name='" + name + '\'' +
                ", description='" + description + '\'' +
                ", tag=" + tag +
                ", status=" + status +
                ", priority=" + priority +
                ", targetTime=" + targetTime +
                ", createdAt=" + getCreatedAt() +
                ", updatedAt=" + updatedAt +
                ", parentId=" + parentId +
                ", treeId=" + treeId +
                '}';
    }
}
