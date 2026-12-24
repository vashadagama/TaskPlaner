package app.repository;

import app.model.TaskTree;

import java.util.List;
import java.util.Optional;

public interface TreeRepository {
    void save(TaskTree tree);

    Optional<TaskTree> findById(Long id);

    Optional<TaskTree> findMain();

    List<TaskTree> findAll();

    void deleteById(Long id);
}
