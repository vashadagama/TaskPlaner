package app.db;

public record DatabaseConfig(String jdbcUrl) {

    public static DatabaseConfig fromEnv() {
        String path = System.getenv().getOrDefault("TASK_MANAGER_DB", "tasks.db");
        return new DatabaseConfig("jdbc:sqlite:" + path);
    }
}
