package app.service;

import app.exception.ValidationException;
import app.instruments.TaskIdGenerator;
import app.model.Task;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.repository.DependencyRepository;
import app.repository.LayoutRepository;
import app.repository.TaskRepository;
import app.repository.TransactionRunner;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class TaskService {

    private final TaskRepository taskRepository;
    private final DependencyRepository dependencyRepository;
    private final LayoutRepository layoutRepository;
    private final TransactionRunner transactionRunner;
    private final GraphService graphService;

    public TaskService(
            TaskRepository taskRepository,
            DependencyRepository dependencyRepository,
            LayoutRepository layoutRepository,
            TransactionRunner transactionRunner
    ) {
        this.taskRepository = Objects.requireNonNull(taskRepository, "taskRepository");
        this.dependencyRepository = dependencyRepository;
        this.layoutRepository = layoutRepository;
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.graphService = dependencyRepository != null
                ? new GraphService(taskRepository, dependencyRepository)
                : null;
    }

    public Task createTask(
            String name,
            String description,
            TaskTag tag,
            int priority,
            LocalDateTime targetTime
    ) {
        Task task = new Task(
                TaskIdGenerator.nextId(),
                name,
                description,
                tag,
                TaskStatus.TODO,
                priority,
                targetTime,
                LocalDateTime.now()
        );
        TaskValidator.validate(task);
        taskRepository.save(task);
        return task;
    }

    public Task updateTask(Task task) {
        TaskValidator.validate(task);
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        return task;
    }

    public Task changeStatus(long id, TaskStatus newStatus) {
        if (newStatus == null) {
            throw new ValidationException("Статус задачи не может быть null");
        }
        Task task = taskRepository.findById(id)
                .orElseThrow(() -> new ValidationException("Задача не найдена: " + id));
        task.setStatus(newStatus);
        taskRepository.save(task);
        // Готовность не хранится и всегда пересчитывается через GraphService по запросу UI.
        return task;
    }

    public void deleteTask(long id) {
        taskRepository.deleteById(id);
    }

    public Optional<Task> findById(long id) {
        return taskRepository.findById(id);
    }

    public List<Task> findAll() {
        return taskRepository.findAll();
    }

    public void addDependency(long fromId, long toId) {
        requireDependencyRepository();
        Runnable action = () -> {
            if (fromId == toId) {
                throw new ValidationException("Задача не может зависеть от самой себя: " + fromId);
            }
            if (taskRepository.findById(fromId).isEmpty()) {
                throw new ValidationException("Задача не найдена: " + fromId);
            }
            if (taskRepository.findById(toId).isEmpty()) {
                throw new ValidationException("Задача не найдена: " + toId);
            }
            if (graphService.wouldCreateCycle(fromId, toId)) {
                throw new ValidationException(
                        "Добавление зависимости создаст цикл: " + fromId + " -> " + toId
                );
            }
            dependencyRepository.add(fromId, toId);
        };

        transactionRunner.execute(action);
    }

    public void removeDependency(long fromId, long toId) {
        requireDependencyRepository();
        dependencyRepository.remove(fromId, toId);
    }

    private void requireDependencyRepository() {
        if (dependencyRepository == null || graphService == null) {
            throw new IllegalStateException("DependencyRepository не настроен для TaskService");
        }
    }
}
