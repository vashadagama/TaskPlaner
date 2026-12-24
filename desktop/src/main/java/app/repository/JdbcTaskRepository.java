package app.repository;

import app.model.Task;
import app.model.TaskTag;

import javax.sql.DataSource;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class JdbcTaskRepository implements TaskRepository {
    private final DataSource dataSource;

    public JdbcTaskRepository(DataSource dataSource) {
        this.dataSource = dataSource;
        initSchema();
    }

    private void initSchema() {
        String sql = """
            CREATE TABLE IF NOT EXISTS tasks (
                id INTEGER PRIMARY KEY,
                name TEXT NOT NULL,
                description TEXT,
                tag_name TEXT NOT NULL,
                tag_color TEXT NOT NULL,
                target_time TEXT,
                done INTEGER NOT NULL DEFAULT 0 CHECK (done IN (0, 1))
            )
            """;
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
        } catch (SQLException e) {
            throw new RuntimeException("Ошибка инициализации таблицы SQLite", e);
        }
    }

    @Override
    public void save(Task task) {
        String sql = """
            INSERT INTO tasks (id, name, description, tag_name, tag_color, done, target_time)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                name = excluded.name,
                description = excluded.description,
                tag_name = excluded.tag_name,
                tag_color = excluded.tag_color,
                done = excluded.done,
                target_time = excluded.target_time
            """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            TaskTag tag = task.getTag();
            ps.setLong(1, task.getId());
            ps.setString(2, task.getName());
            ps.setString(3, task.getDescription());
            ps.setString(4, tag.getName());
            ps.setString(5, tag.getColorHex());
            ps.setInt(6, Boolean.TRUE.equals(task.getDone()) ? 1 : 0);
            ps.setString(7, task.getTargetTime() != null ? task.getTargetTime().toString() : null);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save task " + task.getId(), e);
        }
    }

    @Override
    public Optional<Task> findById(Long id) {
        String sql = """
            SELECT id, name, description, tag_name, tag_color, done, target_time
            FROM tasks
            WHERE id = ?
            """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                return Optional.of(mapRow(rs));
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load task " + id, e);
        }
    }

    @Override
    public List<Task> findAll() {
        String sql = """
            SELECT id, name, description, tag_name, tag_color, done, target_time
            FROM tasks
            """;
        List<Task> result = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                result.add(mapRow(rs));
            }
            return result;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list tasks", e);
        }
    }

    @Override
    public void deleteById(Long id) {
        String sql = "DELETE FROM tasks WHERE id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to delete task by id " + id, e);
        }
    }

    private Task mapRow(ResultSet rs) throws SQLException {
        String rawTargetTime = rs.getString("target_time");
        LocalDateTime targetTime = rawTargetTime != null ? LocalDateTime.parse(rawTargetTime) : null;
        TaskTag tag = new TaskTag(rs.getString("tag_name"), rs.getString("tag_color"));

        return new Task(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("description"),
                tag,
                rs.getInt("done") != 0,
                targetTime
        );
    }
}
