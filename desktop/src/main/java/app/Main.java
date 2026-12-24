package app;

import app.db.DatabaseConfig;
import app.db.DatabaseMigrator;
import app.db.JdbcTransaction;
import app.model.Task;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.repository.DependencyRepository;
import app.repository.JdbcDependencyRepository;
import app.repository.JdbcLayoutRepository;
import app.repository.JdbcTaskRepository;
import app.repository.LayoutRepository;
import app.repository.TaskRepository;
import app.repository.TransactionRunner;
import app.service.TaskService;
import org.sqlite.SQLiteDataSource;

import java.time.LocalDateTime;

public class Main {

    public static void main(String[] args) {
        DatabaseConfig config = DatabaseConfig.fromEnv();
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl(config.jdbcUrl());

        new DatabaseMigrator(dataSource).migrate();

        TaskRepository taskRepository = new JdbcTaskRepository(dataSource);
        DependencyRepository dependencyRepository = new JdbcDependencyRepository(dataSource);
        LayoutRepository layoutRepository = new JdbcLayoutRepository(dataSource);
        TransactionRunner transactionRunner = new JdbcTransaction(dataSource);

        TaskService taskService = new TaskService(
                taskRepository,
                dependencyRepository,
                layoutRepository,
                transactionRunner
        );

        Task task = taskService.createTask(
                "Проверить SQLite",
                "Сохранение и чтение задачи через TaskService",
                new TaskTag("Работа", "#3B82F6"),
                5,
                LocalDateTime.now().plusDays(1)
        );

        taskService.changeStatus(task.getId(), TaskStatus.IN_PROGRESS);

        taskService.findById(task.getId()).ifPresent(found ->
                System.out.println("Найдена: " + found.getName() + " [" + found.getStatus() + "]")
        );
        System.out.println("Всего задач: " + taskService.findAll().size());
    }
}
