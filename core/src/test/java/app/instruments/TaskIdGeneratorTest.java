package app.instruments;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskIdGeneratorTest {

    private static final long EPOCH = 1767225600000L;

    @AfterEach
    void resetGeneratorState() throws Exception {
        setStatic("lastTimestamp", -1L);
        setStatic("sequence", 0L);
    }

    @Test
    void generatesTenThousandUniqueIds() {
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            ids.add(TaskIdGenerator.nextId());
        }
        assertEquals(10_000, ids.size());
    }

    @Test
    void extractCreatedAtReturnsGenerationTime() {
        Instant before = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        long id = TaskIdGenerator.nextId();
        Instant after = Instant.now();

        Instant extracted = TaskIdGenerator.extractCreatedAt(id);
        assertFalse(extracted.isBefore(before), "Время создания не должно быть раньше момента генерации");
        assertFalse(extracted.isAfter(after), "Время создания не должно быть позже момента генерации");
    }

    @Test
    void sequenceOverflowAdvancesTimestamp() throws Exception {
        long currentRelative = Instant.now().toEpochMilli() - EPOCH;
        long future = currentRelative + 10_000L;
        setStatic("lastTimestamp", future);
        setStatic("sequence", 4095L);

        long firstId = TaskIdGenerator.nextId();
        assertEquals(future + 1, firstId >>> 22, "При переполнении счётчика метка времени должна увеличиться на 1 мс");
        assertEquals(0L, firstId & 0xFFFL, "После переполнения sequence должен сброситься в 0");

        long secondId = TaskIdGenerator.nextId();
        assertEquals(future + 1, secondId >>> 22);
        assertEquals(1L, secondId & 0xFFFL);
        assertTrue(secondId > firstId);
    }

    @Test
    void clockGoingBackwardsDoesNotBreakGeneration() throws Exception {
        long currentRelative = Instant.now().toEpochMilli() - EPOCH;
        long future = currentRelative + 60_000L;
        setStatic("lastTimestamp", future);
        setStatic("sequence", 0L);

        long firstId = TaskIdGenerator.nextId();
        long secondId = TaskIdGenerator.nextId();

        assertEquals(future, firstId >>> 22, "При переводе часов назад используется последняя известная метка времени");
        assertEquals(future, secondId >>> 22);
        assertEquals(1L, firstId & 0xFFFL);
        assertEquals(2L, secondId & 0xFFFL);
        assertTrue(secondId > firstId, "Идентификаторы должны оставаться монотонно возрастающими");
    }

    private static void setStatic(String fieldName, long value) throws Exception {
        Field field = TaskIdGenerator.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.setLong(null, value);
    }
}
