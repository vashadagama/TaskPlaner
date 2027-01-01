package app.db;

import app.exception.DataAccessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class DatabaseMigrator {

    private static final Logger log = LoggerFactory.getLogger(DatabaseMigrator.class);
    private static final String MIGRATION_DIR = "db/migration/";
    private static final List<String> MIGRATION_FILES = List.of(
            "V1__init.sql",
            "V2__subtasks.sql",
            "V3__life_trees.sql",
            "V4__manual_positions.sql",
            "V5__dependency_kind.sql",
            "V6__exit_arrows.sql",
            "V7__entry_links.sql",
            "V8__manual_arrow_routes.sql"
    );

    private final DataSource dataSource;

    public DatabaseMigrator(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public void migrate() {
        try (Connection connection = dataSource.getConnection()) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS schema_version (
                            version INTEGER PRIMARY KEY
                        )
                        """);
            }

            int currentVersion = readCurrentVersion(connection);
            for (Map.Entry<Integer, String> migration : loadMigrations().entrySet()) {
                int version = migration.getKey();
                if (version <= currentVersion) {
                    continue;
                }

                log.info("Применение миграции {} (версия {})", migration.getValue(), version);
                String sql = readResource(MIGRATION_DIR + migration.getValue());
                applyMigration(connection, version, sql);
                currentVersion = version;
            }
        } catch (SQLException e) {
            log.error("Ошибка миграции базы данных", e);
            throw new DataAccessException("Ошибка миграции базы данных", e);
        }
    }

    private int readCurrentVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COALESCE(MAX(version), 0) FROM schema_version")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private Map<Integer, String> loadMigrations() {
        Map<Integer, String> migrations = new TreeMap<>();
        for (String fileName : MIGRATION_FILES) {
            if (!fileName.startsWith("V") || !fileName.endsWith(".sql")) {
                throw new IllegalStateException("Неверное имя миграции: " + fileName);
            }
            int separator = fileName.indexOf("__");
            if (separator < 2) {
                throw new IllegalStateException("Неверное имя миграции: " + fileName);
            }
            int version = Integer.parseInt(fileName.substring(1, separator));
            migrations.put(version, fileName);
        }
        return migrations;
    }

    private String readResource(String resourcePath) {
        try (InputStream stream = DatabaseMigrator.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (stream == null) {
                throw new IllegalStateException("Миграция не найдена в ресурсах: " + resourcePath);
            }
            StringBuilder text = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    text.append(line).append('\n');
                }
            }
            return text.toString();
        } catch (Exception e) {
            throw new DataAccessException("Не удалось прочитать миграцию " + resourcePath, e);
        }
    }

    private void applyMigration(Connection connection, int version, String sql) throws SQLException {
        boolean oldAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            for (String statementText : splitStatements(sql)) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(statementText);
                }
            }
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO schema_version (version) VALUES (?)")) {
                ps.setInt(1, version);
                ps.executeUpdate();
            }
            connection.commit();
            log.info("Миграция версии {} применена", version);
        } catch (SQLException | RuntimeException e) {
            try {
                connection.rollback();
            } catch (SQLException rollbackError) {
                e.addSuppressed(rollbackError);
            }
            log.error("Ошибка применения миграции версии {}", version, e);
            if (e instanceof DataAccessException dataAccessException) {
                throw dataAccessException;
            }
            throw new DataAccessException("Ошибка применения миграции версии " + version, e);
        } finally {
            try {
                connection.setAutoCommit(oldAutoCommit);
            } catch (SQLException ignored) {
                // соединение закрывается сразу после миграции
            }
        }
    }

    private List<String> splitStatements(String sql) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("--") || trimmed.isEmpty()) {
                continue;
            }
            current.append(line).append('\n');
        }
        for (String part : current.toString().split(";")) {
            String statement = part.trim();
            if (!statement.isEmpty()) {
                statements.add(statement);
            }
        }
        return statements;
    }
}
