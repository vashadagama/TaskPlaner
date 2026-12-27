package app.repository;

import app.db.JdbcTransaction;
import app.exception.DataAccessException;
import app.model.Task;
import app.model.TaskStatus;
import app.model.TaskTag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class JdbcTaskRepository implements TaskRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcTaskRepository.class);

    private static final String COLUMNS =
            "id, name, description, status, priority, target_time, tag_name, tag_color, updated_at, parent_id, tree_id";

    private final DataSource dataSource;

    public JdbcTaskRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void save(Task task) {
        String sql = """
                INSERT INTO tasks (id, name, description, status, priority, target_time,
                                   tag_name, tag_color, created_at, updated_at, parent_id, tree_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    name = excluded.name,
                    description = excluded.description,
                    status = excluded.status,
                    priority = excluded.priority,
                    target_time = excluded.target_time,
                    tag_name = excluded.tag_name,
                    tag_color = excluded.tag_color,
                    created_at = excluded.created_at,
                    updated_at = excluded.updated_at,
                    parent_id = excluded.parent_id,
                    tree_id = excluded.tree_id
                """;
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            TaskTag tag = task.getTag();
            LocalDateTime createdAt = task.getCreatedAt();
            LocalDateTime updatedAt = task.getUpdatedAt();

            ps.setLong(1, task.getId());
            ps.setString(2, task.getName());
            ps.setString(3, task.getDescription());
            ps.setString(4, task.getStatus().name());
            ps.setInt(5, task.getPriority());
            ps.setString(6, task.getTargetTime() != null ? task.getTargetTime().toString() : null);
            ps.setString(7, tag != null ? tag.getName() : null);
            ps.setString(8, tag != null ? tag.getColorHex() : null);
            ps.setString(9, createdAt != null ? createdAt.toString() : LocalDateTime.now().toString());
            ps.setString(10, updatedAt != null ? updatedAt.toString() : LocalDateTime.now().toString());
            if (task.getParentId() == null) {
                ps.setNull(11, java.sql.Types.INTEGER);
            } else {
                ps.setLong(11, task.getParentId());
            }
            if (task.getTreeId() == null) {
                ps.setNull(12, java.sql.Types.INTEGER);
            } else {
                ps.setLong(12, task.getTreeId());
            }
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось сохранить задачу {}", task.getId(), e);
            throw new DataAccessException("Не удалось сохранить задачу " + task.getId(), e);
        }
    }

    @Override
    public Optional<Task> findById(Long id) {
        String sql = "SELECT " + COLUMNS + " FROM tasks WHERE id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapRow(rs));
            }
        } catch (SQLException e) {
            log.error("Не удалось получить задачу {}", id, e);
            throw new DataAccessException("Не удалось получить задачу " + id, e);
        }
    }

    @Override
    public List<Task> findAll() {
        String sql = "SELECT " + COLUMNS + " FROM tasks ORDER BY id";
        List<Task> result = new ArrayList<>();
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                result.add(mapRow(rs));
            }
            return result;
        } catch (SQLException e) {
            log.error("Не удалось получить список задач", e);
            throw new DataAccessException("Не удалось получить список задач", e);
        }
    }

    @Override
    public void deleteById(Long id) {
        String sql = "DELETE FROM tasks WHERE id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить задачу {}", id, e);
            throw new DataAccessException("Не удалось удалить задачу " + id, e);
        }
    }

    private Task mapRow(ResultSet rs) throws SQLException {
        String rawTargetTime = rs.getString("target_time");
        LocalDateTime targetTime = rawTargetTime != null ? LocalDateTime.parse(rawTargetTime) : null;

        String tagName = rs.getString("tag_name");
        String tagColor = rs.getString("tag_color");
        TaskTag tag = (tagName == null && tagColor == null) ? null : new TaskTag(tagName, tagColor);

        LocalDateTime updatedAt = LocalDateTime.parse(rs.getString("updated_at"));

        long rawParentId = rs.getLong("parent_id");
        Long parentId = rs.wasNull() ? null : rawParentId;

        long rawTreeId = rs.getLong("tree_id");
        Long treeId = rs.wasNull() ? null : rawTreeId;

        return new Task(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("description"),
                tag,
                TaskStatus.valueOf(rs.getString("status")),
                rs.getInt("priority"),
                targetTime,
                updatedAt,
                parentId,
                treeId
        );
    }
}
