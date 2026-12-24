CREATE TABLE task_trees (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL,
    is_main INTEGER NOT NULL DEFAULT 0,
    x REAL NOT NULL DEFAULT 0,
    y REAL NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX idx_task_trees_single_main ON task_trees(is_main) WHERE is_main = 1;

INSERT INTO task_trees (id, name, is_main, x, y)
SELECT 1, 'НАЧАЛО', 1, 0, 0
WHERE NOT EXISTS (SELECT 1 FROM task_trees WHERE is_main = 1);

ALTER TABLE tasks ADD COLUMN tree_id INTEGER REFERENCES task_trees(id) ON DELETE CASCADE;

UPDATE tasks
SET tree_id = (SELECT id FROM task_trees WHERE is_main = 1 LIMIT 1)
WHERE tree_id IS NULL;

CREATE INDEX idx_tasks_tree_id ON tasks(tree_id);