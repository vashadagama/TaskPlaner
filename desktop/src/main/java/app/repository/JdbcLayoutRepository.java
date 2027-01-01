package app.repository;

import app.db.JdbcTransaction;
import app.exception.DataAccessException;
import app.model.ArrowRoute;
import app.model.ArrowRoutePoint;
import app.repository.ArrowRouteRepository;
import app.model.TaskPosition;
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

public class JdbcLayoutRepository implements LayoutRepository, ManualLayoutRepository, ArrowRouteRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcLayoutRepository.class);

    private final DataSource dataSource;

    public JdbcLayoutRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void savePosition(long taskId, double x, double y) {
        String sql = """
                INSERT INTO task_positions (task_id, x, y)
                VALUES (?, ?, ?)
                ON CONFLICT(task_id) DO UPDATE SET
                    x = excluded.x,
                    y = excluded.y
                """;
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.setDouble(2, x);
            ps.setDouble(3, y);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось сохранить позицию задачи {}", taskId, e);
            throw new DataAccessException("Не удалось сохранить позицию задачи " + taskId, e);
        }
    }

    @Override
    public Optional<TaskPosition> findPosition(long taskId) {
        String sql = "SELECT x, y FROM task_positions WHERE task_id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new TaskPosition(taskId, rs.getDouble("x"), rs.getDouble("y")));
            }
        } catch (SQLException e) {
            log.error("Не удалось получить позицию задачи {}", taskId, e);
            throw new DataAccessException("Не удалось получить позицию задачи " + taskId, e);
        }
    }

    @Override
    public List<TaskPosition> findAll() {
        String sql = "SELECT task_id, x, y FROM task_positions ORDER BY task_id";
        List<TaskPosition> result = new ArrayList<>();
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                result.add(new TaskPosition(rs.getLong("task_id"), rs.getDouble("x"), rs.getDouble("y")));
            }
            return result;
        } catch (SQLException e) {
            log.error("Не удалось получить список позиций", e);
            throw new DataAccessException("Не удалось получить список позиций", e);
        }
    }

    @Override
    public void deletePosition(long taskId) {
        String sql = "DELETE FROM task_positions WHERE task_id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить позицию задачи {}", taskId, e);
            throw new DataAccessException("Не удалось удалить позицию задачи " + taskId, e);
        }
    }

    @Override
    public void saveManualPosition(long taskId, double x, double y) {
        String sql = """
                INSERT INTO task_manual_positions (task_id, x, y)
                VALUES (?, ?, ?)
                ON CONFLICT(task_id) DO UPDATE SET
                    x = excluded.x,
                    y = excluded.y
                """;
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.setDouble(2, x);
            ps.setDouble(3, y);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось сохранить ручную позицию задачи {}", taskId, e);
            throw new DataAccessException("Не удалось сохранить ручную позицию задачи " + taskId, e);
        }
    }

    @Override
    public List<TaskPosition> findAllManualPositions() {
        String sql = "SELECT task_id, x, y FROM task_manual_positions ORDER BY task_id";
        List<TaskPosition> result = new ArrayList<>();
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                result.add(new TaskPosition(rs.getLong("task_id"), rs.getDouble("x"), rs.getDouble("y")));
            }
            return result;
        } catch (SQLException e) {
            log.error("Не удалось получить список ручных позиций", e);
            throw new DataAccessException("Не удалось получить список ручных позиций", e);
        }
    }

    @Override
    public void deleteManualPosition(long taskId) {
        String sql = "DELETE FROM task_manual_positions WHERE task_id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить ручную позицию задачи {}", taskId, e);
            throw new DataAccessException("Не удалось удалить ручную позицию задачи " + taskId, e);
        }
    }

    @Override
    public void clearManualPositions() {
        String sql = "DELETE FROM task_manual_positions";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement()) {
            statement.executeUpdate(sql);
        } catch (SQLException e) {
            log.error("Не удалось очистить ручные позиции", e);
            throw new DataAccessException("Не удалось очистить ручные позиции", e);
        }
    }

    @Override
    public List<ArrowRoute> findAllArrowRoutes() {
        String sql = """
                SELECT link_kind, anchor_task_id, from_task_id, to_task_id, point_order, dx, dy
                FROM task_arrow_routes
                ORDER BY link_kind, anchor_task_id, from_task_id, to_task_id, point_order
                """;
        List<ArrowRoute> result = new ArrayList<>();
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                result.add(new ArrowRoute(
                        rs.getString("link_kind"),
                        rs.getLong("anchor_task_id"),
                        rs.getLong("from_task_id"),
                        rs.getLong("to_task_id"),
                        rs.getInt("point_order"),
                        rs.getDouble("dx"),
                        rs.getDouble("dy")
                ));
            }
            return result;
        } catch (SQLException e) {
            log.error("Не удалось прочитать ручные маршруты стрелок", e);
            throw new DataAccessException("Не удалось прочитать ручные маршруты стрелок", e);
        }
    }

    @Override
    public void replaceArrowRoute(String linkKind, long anchorTaskId, long fromTaskId, long toTaskId,
                                  List<ArrowRoutePoint> points) {
        String deleteSql = """
                DELETE FROM task_arrow_routes
                WHERE link_kind = ? AND anchor_task_id = ? AND from_task_id = ? AND to_task_id = ?
                """;
        String insertSql = """
                INSERT INTO task_arrow_routes
                    (link_kind, anchor_task_id, from_task_id, to_task_id, point_order, dx, dy)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """;
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource)) {
            try (PreparedStatement ps = handle.connection.prepareStatement(deleteSql)) {
                ps.setString(1, linkKind);
                ps.setLong(2, anchorTaskId);
                ps.setLong(3, fromTaskId);
                ps.setLong(4, toTaskId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = handle.connection.prepareStatement(insertSql)) {
                for (int i = 0; i < points.size(); i++) {
                    ArrowRoutePoint point = points.get(i);
                    ps.setString(1, linkKind);
                    ps.setLong(2, anchorTaskId);
                    ps.setLong(3, fromTaskId);
                    ps.setLong(4, toTaskId);
                    ps.setInt(5, i);
                    ps.setDouble(6, point.dx());
                    ps.setDouble(7, point.dy());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        } catch (SQLException e) {
            log.error("Не удалось сохранить ручной маршрут стрелки {} -> {}", fromTaskId, toTaskId, e);
            throw new DataAccessException("Не удалось сохранить ручной маршрут стрелки", e);
        }
    }

    @Override
    public void deleteArrowRoute(String linkKind, long anchorTaskId, long fromTaskId, long toTaskId) {
        String sql = """
                DELETE FROM task_arrow_routes
                WHERE link_kind = ? AND anchor_task_id = ? AND from_task_id = ? AND to_task_id = ?
                """;
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setString(1, linkKind);
            ps.setLong(2, anchorTaskId);
            ps.setLong(3, fromTaskId);
            ps.setLong(4, toTaskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить ручной маршрут стрелки {} -> {}", fromTaskId, toTaskId, e);
            throw new DataAccessException("Не удалось удалить ручной маршрут стрелки", e);
        }
    }

    @Override
    public void deleteArrowRoutesForLink(String linkKind, long fromTaskId, long toTaskId) {
        String sql = """
                DELETE FROM task_arrow_routes
                WHERE link_kind = ? AND from_task_id = ? AND to_task_id = ?
                """;
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setString(1, linkKind);
            ps.setLong(2, fromTaskId);
            ps.setLong(3, toTaskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить ручные маршруты связи {} -> {}", fromTaskId, toTaskId, e);
            throw new DataAccessException("Не удалось удалить ручные маршруты связи", e);
        }
    }

    @Override
    public void deleteArrowRoutesForTask(long taskId) {
        String sql = """
                DELETE FROM task_arrow_routes
                WHERE anchor_task_id = ? OR from_task_id = ? OR to_task_id = ?
                """;
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.setLong(2, taskId);
            ps.setLong(3, taskId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить ручные маршруты задачи {}", taskId, e);
            throw new DataAccessException("Не удалось удалить ручные маршруты задачи " + taskId, e);
        }
    }

    @Override
    public void clearArrowRoutes() {
        String sql = "DELETE FROM task_arrow_routes";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement()) {
            statement.executeUpdate(sql);
        } catch (SQLException e) {
            log.error("Не удалось очистить ручные маршруты стрелок", e);
            throw new DataAccessException("Не удалось очистить ручные маршруты стрелок", e);
        }
    }
}
