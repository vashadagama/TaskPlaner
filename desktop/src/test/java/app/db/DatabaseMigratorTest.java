package app.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseMigratorTest {

    @TempDir
    Path tempDir;

    @Test
    void migrationIsIdempotent() throws Exception {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("test.db").toAbsolutePath());

        DatabaseMigrator migrator = new DatabaseMigrator(dataSource);
        migrator.migrate();
        migrator.migrate();

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM schema_version")) {
                rs.next();
                assertEquals(8, rs.getInt(1));
            }
            try (ResultSet rs = statement.executeQuery("SELECT MAX(version) FROM schema_version")) {
                rs.next();
                assertEquals(8, rs.getInt(1));
            }
            boolean hasDependencyKind = false;
            try (ResultSet rs = statement.executeQuery("PRAGMA table_info(task_dependencies)")) {
                while (rs.next()) {
                    if ("kind".equals(rs.getString("name"))) {
                        hasDependencyKind = true;
                    }
                }
            }
            assertTrue(hasDependencyKind);
            boolean hasManualPositions = false;
            try (ResultSet rs = statement.executeQuery(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'task_manual_positions'")) {
                rs.next();
                hasManualPositions = rs.getInt(1) == 1;
            }
            assertTrue(hasManualPositions);

            boolean hasTaskExits = false;
            try (ResultSet rs = statement.executeQuery(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'task_exits'")) {
                rs.next();
                hasTaskExits = rs.getInt(1) == 1;
            }
            assertTrue(hasTaskExits);

            boolean hasTaskEntries = false;
            try (ResultSet rs = statement.executeQuery(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'task_entries'")) {
                rs.next();
                hasTaskEntries = rs.getInt(1) == 1;
            }
            assertTrue(hasTaskEntries);

            boolean hasArrowRoutes = false;
            try (ResultSet rs = statement.executeQuery(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'task_arrow_routes'")) {
                rs.next();
                hasArrowRoutes = rs.getInt(1) == 1;
            }
            assertTrue(hasArrowRoutes);

            boolean hasParentId = false;
            boolean hasTreeId = false;
            try (ResultSet rs = statement.executeQuery("PRAGMA table_info(tasks)")) {
                while (rs.next()) {
                    String name = rs.getString("name");
                    if ("parent_id".equals(name)) {
                        hasParentId = true;
                    }
                    if ("tree_id".equals(name)) {
                        hasTreeId = true;
                    }
                }
            }
            assertTrue(hasParentId);
            assertTrue(hasTreeId);

            try (ResultSet rs = statement.executeQuery(
                    "SELECT id, name, is_main, x, y FROM task_trees WHERE is_main = 1")) {
                assertTrue(rs.next());
                assertEquals("НАЧАЛО", rs.getString("name"));
                assertEquals(1, rs.getInt("is_main"));
                assertEquals(0.0, rs.getDouble("x"), 0.001);
                assertEquals(0.0, rs.getDouble("y"), 0.001);
        }
        }
    }

    @Test
    void v3BackfillsExistingTasksIntoMainTree() throws Exception {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("upgrade.db").toAbsolutePath());

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(true);
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE schema_version (version INTEGER PRIMARY KEY)");
                executeScript(statement, "db/migration/V1__init.sql");
                executeScript(statement, "db/migration/V2__subtasks.sql");
                statement.execute("INSERT INTO schema_version (version) VALUES (1)");
                statement.execute("INSERT INTO schema_version (version) VALUES (2)");
            }
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO tasks (id, name, description, status, priority, target_time, "
                            + "tag_name, tag_color, created_at, updated_at, parent_id) "
                            + "VALUES (?, ?, '', 'TODO', 0, NULL, 'Работа', '#3B82F6', ?, ?, NULL)")) {
                ps.setLong(1, 42L);
                ps.setString(2, "Старая задача");
                ps.setString(3, "2026-01-01T10:00");
                ps.setString(4, "2026-01-01T10:00");
                ps.executeUpdate();
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute("INSERT INTO tasks (id, name, description, status, priority, target_time, "
                        + "tag_name, tag_color, created_at, updated_at, parent_id) "
                        + "VALUES (43, 'Вторая старая задача', '', 'TODO', 0, NULL, 'Работа', '#3B82F6', "
                        + "'2026-01-01T10:00', '2026-01-01T10:00', NULL)");
                statement.execute("INSERT INTO task_dependencies (from_task_id, to_task_id) VALUES (42, 43)");
            }
        }

        new DatabaseMigrator(dataSource).migrate();

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery("SELECT MAX(version) FROM schema_version")) {
                rs.next();
                assertEquals(8, rs.getInt(1));
            }
            long mainId;
            try (ResultSet rs = statement.executeQuery("SELECT id FROM task_trees WHERE is_main = 1")) {
                assertTrue(rs.next());
                mainId = rs.getLong(1);
            }
            try (ResultSet rs = statement.executeQuery("SELECT tree_id FROM tasks WHERE id = 42")) {
                assertTrue(rs.next());
                assertEquals(mainId, rs.getLong(1));
            }
            try (ResultSet rs = statement.executeQuery(
                    "SELECT kind FROM task_dependencies WHERE from_task_id = 42 AND to_task_id = 43")) {
                assertTrue(rs.next());
                assertEquals("REQUIRED", rs.getString(1));
            }
        }
    }

    private static void executeScript(Statement statement, String resource) throws Exception {
        try (InputStream stream = DatabaseMigratorTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertTrue(stream != null, "Ресурс не найден: " + resource);
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            for (String part : sql.split(";")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    statement.execute(trimmed);
                }
            }
        }
    }
}
