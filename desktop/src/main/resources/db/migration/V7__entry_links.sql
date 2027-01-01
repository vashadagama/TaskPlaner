CREATE TABLE task_entries (
    parent_task_id INTEGER NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    task_id INTEGER NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    PRIMARY KEY (parent_task_id, task_id),
    CHECK (parent_task_id <> task_id)
);
