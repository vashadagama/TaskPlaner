package app.db;

import app.exception.DataAccessException;
import app.repository.TransactionRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.function.Supplier;

public class JdbcTransaction implements TransactionRunner {

    private static final Logger log = LoggerFactory.getLogger(JdbcTransaction.class);
    private static final ThreadLocal<Connection> CURRENT_CONNECTION = new ThreadLocal<>();

    private final DataSource dataSource;

    public JdbcTransaction(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public <T> T execute(Supplier<T> action) {
        if (CURRENT_CONNECTION.get() != null) {
            return action.get();
        }

        try (Connection connection = dataSource.getConnection()) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON");
            }
            connection.setAutoCommit(false);
            CURRENT_CONNECTION.set(connection);
            try {
                T result = action.get();
                connection.commit();
                return result;
            } catch (RuntimeException | Error e) {
                rollbackQuietly(connection, e);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(connection, e);
                throw new DataAccessException("Ошибка фиксации транзакции", e);
            } finally {
                CURRENT_CONNECTION.remove();
            }
        } catch (SQLException e) {
            log.error("Ошибка выполнения транзакции", e);
            throw new DataAccessException("Ошибка выполнения транзакции", e);
        }
    }

    /**
     * Возвращает соединение для репозитория. Внутри транзакции это общее соединение,
     * которое нельзя закрывать; вне транзакции открывается новое соединение.
     */
    public static Handle openConnection(DataSource dataSource) throws SQLException {
        Connection transactional = CURRENT_CONNECTION.get();
        if (transactional != null) {
            return new Handle(transactional, false);
        }
        Connection connection = dataSource.getConnection();
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return new Handle(connection, true);
    }

    private static void rollbackQuietly(Connection connection, Throwable original) {
        try {
            connection.rollback();
        } catch (SQLException rollbackError) {
            original.addSuppressed(rollbackError);
            log.error("Ошибка отката транзакции", rollbackError);
        }
    }

    public static final class Handle implements AutoCloseable {
        public final Connection connection;
        private final boolean close;

        private Handle(Connection connection, boolean close) {
            this.connection = connection;
            this.close = close;
        }

        @Override
        public void close() throws SQLException {
            if (close) {
                connection.close();
            }
        }
    }
}
