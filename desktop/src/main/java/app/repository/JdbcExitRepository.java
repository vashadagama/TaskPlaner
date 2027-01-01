package app.repository;

import app.db.JdbcTransaction;
import app.exception.DataAccessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class JdbcExitRepository implements ExitRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcExitRepository.class);

    private final DataSource dataSource;

    public JdbcExitRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void add(long taskId) {
        String sql = "INSERT OR IGNORE INTO task_exits (task_id) VALUES (?)";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось добавить стрелку выхода для задачи {}", taskId, e);
            throw new DataAccessException("Не удалось добавить стрелку выхода для задачи " + taskId, e);
        }
    }

    @Override
    public void remove(long taskId) {
        String sql = "DELETE FROM task_exits WHERE task_id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить стрелку выхода для задачи {}", taskId, e);
            throw new DataAccessException("Не удалось удалить стрелку выхода для задачи " + taskId, e);
        }
    }

    @Override
    public void removeAllForTask(long taskId) {
        remove(taskId);
    }

    @Override
    public List<Long> findAllTaskIds() {
        String sql = "SELECT task_id FROM task_exits ORDER BY task_id";
        List<Long> result = new ArrayList<>();
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                result.add(rs.getLong(1));
            }
            return result;
        } catch (SQLException e) {
            log.error("Не удалось получить список стрелок выхода", e);
            throw new DataAccessException("Не удалось получить список стрелок выхода", e);
        }
    }
}
