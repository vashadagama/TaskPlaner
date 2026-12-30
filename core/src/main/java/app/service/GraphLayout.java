package app.service;

import app.model.TaskDependency;
import app.model.TaskPosition;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class GraphLayout {

    public static final double START_X = 80.0;
    public static final double START_Y = 80.0;
    public static final double LAYER_GAP = 190.0;
    public static final double ROW_GAP = 280.0;

    private GraphLayout() {
    }

    /**
     * Вертикальная послойная раскладка: слой узла = максимальный слой его предшественников + 1.
     * Слои растут сверху вниз, а узлы одного слоя идут слева направо в порядке топологической сортировки.
     */
    public static Map<Long, TaskPosition> layered(List<Long> topologicalOrder, List<TaskDependency> dependencies) {
        Map<Long, Integer> layerByTask = new LinkedHashMap<>();
        for (Long taskId : topologicalOrder) {
            layerByTask.put(taskId, 0);
        }

        for (Long taskId : topologicalOrder) {
            int maxPredecessorLayer = -1;
            for (TaskDependency dependency : dependencies) {
                if (dependency.toId() == taskId && layerByTask.containsKey(dependency.fromId())) {
                    maxPredecessorLayer = Math.max(maxPredecessorLayer, layerByTask.get(dependency.fromId()));
                }
            }
            if (maxPredecessorLayer >= 0) {
                layerByTask.put(taskId, maxPredecessorLayer + 1);
            }
        }

        Map<Integer, Integer> nextColByLayer = new LinkedHashMap<>();
        Map<Long, TaskPosition> result = new LinkedHashMap<>();
        for (Long taskId : topologicalOrder) {
            int layer = layerByTask.get(taskId);
            int column = nextColByLayer.merge(layer, 1, Integer::sum) - 1;
            result.put(taskId, new TaskPosition(
                    taskId,
                    START_X + column * ROW_GAP,
                    START_Y + layer * LAYER_GAP
            ));
        }
        return result;
    }
}
