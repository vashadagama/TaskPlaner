package app.repository;

import app.db.JdbcTransaction;
import app.exception.DataAccessException;
import app.model.DependencyKind;
import app.model.TaskDependency;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class JdbcDependencyRepository implements DependencyRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcDependencyRepository.class);

    private final DataSource dataSource;

    public JdbcDependencyRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void add(long fromId, long toId, DependencyKind kind) {
        String sql = "INSERT INTO task_dependencies (from_task_id, to_task_id, kind) VALUES (?, ?, ?)";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, fromId);
            ps.setLong(2, toId);
            ps.setString(3, (kind == null ? DependencyKind.REQUIRED : kind).name());
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось добавить зависимость {} -> {}", fromId, toId, e);
            throw new DataAccessException("Не удалось добавить зависимость " + fromId + " -> " + toId, e);
        }
    }

    @Override
    public void updateKind(long fromId, long toId, DependencyKind kind) {
        String sql = "UPDATE task_dependencies SET kind = ? WHERE from_task_id = ? AND to_task_id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setString(1, (kind == null ? DependencyKind.REQUIRED : kind).name());
            ps.setLong(2, fromId);
            ps.setLong(3, toId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось изменить тип зависимости {} -> {}", fromId, toId, e);
            throw new DataAccessException("Не удалось изменить тип зависимости " + fromId + " -> " + toId, e);
        }
    }

    @Override
    public void remove(long fromId, long toId) {
        String sql = "DELETE FROM task_dependencies WHERE from_task_id = ? AND to_task_id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, fromId);
            ps.setLong(2, toId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить зависимость {} -> {}", fromId, toId, e);
            throw new DataAccessException("Не удалось удалить зависимость " + fromId + " -> " + toId, e);
        }
    }

    @Override
    public void removeAllForTask(long taskId) {
        String sql = "DELETE FROM task_dependencies WHERE from_task_id = ? OR to_task_id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.setLong(2, taskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить зависимости задачи {}", taskId, e);
            throw new DataAccessException("Не удалось удалить зависимости задачи " + taskId, e);
        }
    }

    @Override
    public List<TaskDependency> findAll() {
        String sql = """
                SELECT from_task_id, to_task_id, kind
                FROM task_dependencies
                ORDER BY from_task_id, to_task_id
                """;
        List<TaskDependency> result = new ArrayList<>();
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                result.add(new TaskDependency(
                        rs.getLong(1),
                        rs.getLong(2),
                        DependencyKind.fromDb(rs.getString(3))
                ));
            }
            return result;
        } catch (SQLException e) {
            log.error("Не удалось получить список зависимостей", e);
            throw new DataAccessException("Не удалось получить список зависимостей", e);
        }
    }

    @Override
    public Optional<TaskDependency> find(long fromId, long toId) {
        String sql = """
                SELECT from_task_id, to_task_id, kind
                FROM task_dependencies
                WHERE from_task_id = ? AND to_task_id = ?
                """;
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, fromId);
            ps.setLong(2, toId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new TaskDependency(
                        rs.getLong(1),
                        rs.getLong(2),
                        DependencyKind.fromDb(rs.getString(3))
                ));
            }
        } catch (SQLException e) {
            log.error("Не удалось получить зависимость {} -> {}", fromId, toId, e);
            throw new DataAccessException("Не удалось получить зависимость " + fromId + " -> " + toId, e);
        }
    }

    @Override
    public List<Long> findPredecessors(long taskId) {
        return findIds(
                "SELECT from_task_id FROM task_dependencies WHERE to_task_id = ? ORDER BY from_task_id",
                taskId,
                "предшественников"
        );
    }

    @Override
    public List<Long> findSuccessors(long taskId) {
        return findIds(
                "SELECT to_task_id FROM task_dependencies WHERE from_task_id = ? ORDER BY to_task_id",
                taskId,
                "последователей"
        );
    }

    @Override
    public List<Long> findRequiredPredecessors(long taskId) {
        return findIds(
                "SELECT from_task_id FROM task_dependencies "
                        + "WHERE to_task_id = ? AND kind = 'REQUIRED' ORDER BY from_task_id",
                taskId,
                "обязательных предшественников"
        );
    }

    @Override
    public List<Long> findRequiredSuccessors(long taskId) {
        return findIds(
                "SELECT to_task_id FROM task_dependencies "
                        + "WHERE from_task_id = ? AND kind = 'REQUIRED' ORDER BY to_task_id",
                taskId,
                "обязательных последователей"
        );
    }

    private List<Long> findIds(String sql, long taskId, String description) {
        List<Long> result = new ArrayList<>();
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(rs.getLong(1));
                }
            }
            return result;
        } catch (SQLException e) {
            log.error("Не удалось получить список {} для задачи {}", description, taskId, e);
            throw new DataAccessException("Не удалось получить список " + description + " для задачи " + taskId, e);
        }
    }
}
