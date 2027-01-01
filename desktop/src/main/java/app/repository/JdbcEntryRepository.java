package app.repository;

import app.db.JdbcTransaction;
import app.exception.DataAccessException;
import app.model.TaskEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class JdbcEntryRepository implements EntryRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcEntryRepository.class);

    private final DataSource dataSource;

    public JdbcEntryRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void add(long parentId, long taskId) {
        String sql = "INSERT OR IGNORE INTO task_entries (parent_task_id, task_id) VALUES (?, ?)";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, parentId);
            ps.setLong(2, taskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось добавить входную линию {} -> {}", parentId, taskId, e);
            throw new DataAccessException("Не удалось добавить входную линию", e);
        }
    }

    @Override
    public void remove(long parentId, long taskId) {
        String sql = "DELETE FROM task_entries WHERE parent_task_id = ? AND task_id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, parentId);
            ps.setLong(2, taskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить входную линию {} -> {}", parentId, taskId, e);
            throw new DataAccessException("Не удалось удалить входную линию", e);
        }
    }

    @Override
    public void removeAllForTask(long taskId) {
        String sql = "DELETE FROM task_entries WHERE parent_task_id = ? OR task_id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.setLong(2, taskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить входные линии задачи {}", taskId, e);
            throw new DataAccessException("Не удалось удалить входные линии задачи", e);
        }
    }

    @Override
    public List<TaskEntry> findAll() {
        String sql = "SELECT parent_task_id, task_id FROM task_entries ORDER BY parent_task_id, task_id";
        List<TaskEntry> result = new ArrayList<>();
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                result.add(new TaskEntry(rs.getLong(1), rs.getLong(2)));
            }
            return result;
        } catch (SQLException e) {
            log.error("Не удалось получить список входных линий", e);
            throw new DataAccessException("Не удалось получить список входных линий", e);
        }
    }
}
