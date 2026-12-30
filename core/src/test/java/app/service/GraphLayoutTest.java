package app.service;

import app.model.TaskDependency;
import app.model.TaskPosition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphLayoutTest {

    @Test
    void chainIsLaidOutTopToBottom() {
        Map<Long, TaskPosition> layout = GraphLayout.layered(
                List.of(1L, 2L, 3L),
                List.of(new TaskDependency(1L, 2L), new TaskDependency(2L, 3L))
        );

        TaskPosition a = layout.get(1L);
        TaskPosition b = layout.get(2L);
        TaskPosition c = layout.get(3L);
        assertTrue(a.y() < b.y());
        assertTrue(b.y() < c.y());
        assertEquals(GraphLayout.START_X, a.x());
        assertEquals(GraphLayout.START_X, b.x());
        assertEquals(GraphLayout.START_X, c.x());
    }

    @Test
    void diamondUsesVerticalLayersAndPlacesSameLayerSideBySide() {
        Map<Long, TaskPosition> layout = GraphLayout.layered(
                List.of(1L, 2L, 3L, 4L),
                List.of(
                        new TaskDependency(1L, 2L),
                        new TaskDependency(1L, 3L),
                        new TaskDependency(2L, 4L),
                        new TaskDependency(3L, 4L)
                )
        );

        TaskPosition a = layout.get(1L);
        TaskPosition b = layout.get(2L);
        TaskPosition c = layout.get(3L);
        TaskPosition d = layout.get(4L);

        assertTrue(a.y() < b.y());
        assertEquals(b.y(), c.y());
        assertEquals(b.y() + GraphLayout.LAYER_GAP, d.y());
        assertTrue(b.x() < c.x());
        assertEquals(GraphLayout.START_X, a.x());
        assertEquals(GraphLayout.START_X, d.x());
    }

    @Test
    void independentTasksShareLayerAndStandSideBySide() {
        Map<Long, TaskPosition> layout = GraphLayout.layered(List.of(1L, 2L), List.of());

        TaskPosition first = layout.get(1L);
        TaskPosition second = layout.get(2L);
        assertEquals(first.y(), second.y());
        assertTrue(first.x() < second.x());
    }

    @Test
    void emptyGraphProducesEmptyLayout() {
        assertTrue(GraphLayout.layered(List.of(), List.of()).isEmpty());
    }
}
