package app.repository;

import java.util.function.Supplier;

public interface TransactionRunner {

    <T> T execute(Supplier<T> action);

    default void execute(Runnable action) {
        execute(() -> {
            action.run();
            return null;
        });
    }

    static TransactionRunner direct() {
        return new TransactionRunner() {
            @Override
            public <T> T execute(Supplier<T> action) {
                return action.get();
            }
        };
    }
}
