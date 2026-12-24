package app.model;

/**
 * Тип зависимости между задачами.
 *
 * <ul>
 *   <li>{@link #REQUIRED} — обязательная связь (И): задача-цель не может быть начата
 *       или выполнена, пока этот предшественник не выполнен (сплошная стрелка);</li>
 *   <li>{@link #ALTERNATIVE} — альтернативный путь (ИЛИ): если у цели есть такие связи,
 *       достаточно выполнить хотя бы одного из альтернативных предшественников
 *       (штрихпунктирная стрелка);</li>
 *   <li>{@link #OPTIONAL} — необязательная связь: показывается пунктирной стрелкой
 *       и не блокирует цель, но сохраняет порядок и участвует в проверке циклов
 *       и раскладке.</li>
 * </ul>
 */
public enum DependencyKind {
    REQUIRED,
    ALTERNATIVE,
    OPTIONAL;

    /** Блокирует ли этот тип зависимость до выполнения условия (не OPTIONAL). */
    public boolean blocking() {
        return this != OPTIONAL;
    }

    public static DependencyKind fromDb(String value) {
        if (value == null || value.isBlank()) {
            return REQUIRED;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return REQUIRED;
        }
    }
}
