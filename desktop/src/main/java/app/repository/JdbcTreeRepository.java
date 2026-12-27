package app.repository;

import app.db.JdbcTransaction;
import app.exception.DataAccessException;
import app.model.TaskTree;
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

public class JdbcTreeRepository implements TreeRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcTreeRepository.class);

    private final DataSource dataSource;

    public JdbcTreeRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void save(TaskTree tree) {
        String sql = """
                INSERT INTO task_trees (id, name, is_main, x, y)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    name = excluded.name,
                    is_main = excluded.is_main,
                    x = excluded.x,
                    y = excluded.y
                """;
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, tree.id());
            ps.setString(2, tree.name());
            ps.setInt(3, tree.main() ? 1 : 0);
            ps.setDouble(4, tree.x());
            ps.setDouble(5, tree.y());
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось сохранить дерево {}", tree.id(), e);
            throw new DataAccessException("Не удалось сохранить дерево " + tree.id(), e);
        }
    }

    @Override
    public Optional<TaskTree> findById(Long id) {
        String sql = "SELECT id, name, is_main, x, y FROM task_trees WHERE id = ?";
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
            log.error("Не удалось получить дерево {}", id, e);
            throw new DataAccessException("Не удалось получить дерево " + id, e);
        }
    }

    @Override
    public Optional<TaskTree> findMain() {
        String sql = "SELECT id, name, is_main, x, y FROM task_trees WHERE is_main = 1 LIMIT 1";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            if (!rs.next()) {
                return Optional.empty();
            }
            return Optional.of(mapRow(rs));
        } catch (SQLException e) {
            log.error("Не удалось получить основное дерево", e);
            throw new DataAccessException("Не удалось получить основное дерево", e);
        }
    }

    @Override
    public List<TaskTree> findAll() {
        String sql = "SELECT id, name, is_main, x, y FROM task_trees ORDER BY is_main DESC, id";
        List<TaskTree> result = new ArrayList<>();
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             Statement statement = handle.connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                result.add(mapRow(rs));
            }
            return result;
        } catch (SQLException e) {
            log.error("Не удалось получить список деревьев", e);
            throw new DataAccessException("Не удалось получить список деревьев", e);
        }
    }

    @Override
    public void deleteById(Long id) {
        String sql = "DELETE FROM task_trees WHERE id = ?";
        try (JdbcTransaction.Handle handle = JdbcTransaction.openConnection(dataSource);
             PreparedStatement ps = handle.connection.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Не удалось удалить дерево {}", id, e);
            throw new DataAccessException("Не удалось удалить дерево " + id, e);
        }
    }

    private TaskTree mapRow(ResultSet rs) throws SQLException {
        return new TaskTree(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getInt("is_main") != 0,
                rs.getDouble("x"),
                rs.getDouble("y")
        );
    }
}