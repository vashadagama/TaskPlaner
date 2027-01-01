CREATE TABLE task_arrow_routes (
    link_kind TEXT NOT NULL CHECK (link_kind IN ('DEPENDENCY', 'ENTRY')),
    anchor_task_id INTEGER NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    from_task_id INTEGER NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    to_task_id INTEGER NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    point_order INTEGER NOT NULL,
    dx REAL NOT NULL,
    dy REAL NOT NULL,
    PRIMARY KEY (link_kind, anchor_task_id, from_task_id, to_task_id, point_order)
);

CREATE INDEX idx_task_arrow_routes_anchor ON task_arrow_routes(anchor_task_id);
CREATE INDEX idx_task_arrow_routes_from ON task_arrow_routes(from_task_id, to_task_id);
