package app;

import app.db.DatabaseConfig;
import app.db.DatabaseMigrator;
import app.db.JdbcTransaction;
import app.repository.DependencyRepository;
import app.repository.EntryRepository;
import app.repository.ExitRepository;
import app.repository.JdbcExitRepository;
import app.repository.JdbcEntryRepository;
import app.repository.JdbcDependencyRepository;
import app.repository.JdbcLayoutRepository;
import app.repository.JdbcTaskRepository;
import app.repository.JdbcTreeRepository;
import app.repository.LayoutRepository;
import app.repository.TaskRepository;
import app.repository.TransactionRunner;
import app.repository.TreeRepository;
import app.service.GraphService;
import app.service.TaskService;
import app.ui.MainFrame;
import app.ui.OmarchyTheme;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sqlite.SQLiteDataSource;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

public final class DesktopApp {

    private static final Logger log = LoggerFactory.getLogger(DesktopApp.class);

    private DesktopApp() {
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            OmarchyTheme.install();
            try {
                DatabaseConfig config = DatabaseConfig.fromEnv();
                SQLiteDataSource dataSource = new SQLiteDataSource();
                dataSource.setUrl(config.jdbcUrl());

                new DatabaseMigrator(dataSource).migrate();

                TaskRepository taskRepository = new JdbcTaskRepository(dataSource);
                DependencyRepository dependencyRepository = new JdbcDependencyRepository(dataSource);
                LayoutRepository layoutRepository = new JdbcLayoutRepository(dataSource);
                TreeRepository treeRepository = new JdbcTreeRepository(dataSource);
                ExitRepository exitRepository = new JdbcExitRepository(dataSource);
                EntryRepository entryRepository = new JdbcEntryRepository(dataSource);
                TransactionRunner transactionRunner = new JdbcTransaction(dataSource);

                TaskService taskService = new TaskService(
                        taskRepository,
                        dependencyRepository,
                        layoutRepository,
                        treeRepository,
                        exitRepository,
                        entryRepository,
                        transactionRunner
                );
                GraphService graphService = new GraphService(taskRepository, dependencyRepository);

                MainFrame frame = new MainFrame(taskService, graphService, layoutRepository);
                frame.setVisible(true);
            } catch (RuntimeException e) {
                log.error("Не удалось запустить Task Planner", e);
                JOptionPane.showMessageDialog(
                        null,
                        "Не удалось запустить Task Planner: " + e.getMessage(),
                        "Task Planner",
                        JOptionPane.ERROR_MESSAGE
                );
            }
        });
    }
}
