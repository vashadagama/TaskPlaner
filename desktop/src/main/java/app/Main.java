package app;

import app.model.Task;
import app.model.TaskTag;
import app.repository.JdbcTaskRepository;
import app.repository.TaskRepository;
import org.sqlite.SQLiteDataSource;

import javax.sql.DataSource;
import java.time.LocalDateTime;

public class Main {
    public static void main(String[] args) {
        DataSource dataSource = createSqliteDataSource("jdbc:sqlite:tasks.db");
        TaskRepository repository = new JdbcTaskRepository(dataSource);

        TaskTag tag = new TaskTag("Работа", "#3B82F6");
        Task task = new Task(
                "Проверить SQLite",
                "Сохранение и чтение задачи",
                tag,
                LocalDateTime.now().plusDays(1)
        );

        repository.save(task);

        repository.findById(task.getId()).ifPresent(found ->
                System.out.println("Найдена: " + found.getName() + " [" + found.getTag().getName() + "]")
        );

        System.out.println("Всего задач: " + repository.findAll().size());
    }

    private static DataSource createSqliteDataSource(String jdbcUrl) {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl(jdbcUrl);
        return dataSource;
    }
}
