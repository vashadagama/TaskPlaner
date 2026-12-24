package app.instruments;

import java.security.SecureRandom;
import java.time.Instant;

public final class TaskIdGenerator {
    // Точка отсчета: 2026-01-01T00:00:00Z
    private static final long EPOCH = 1767225600000L;

    // 10 бит под случайный ID сессии/устройства (0..1023)
    private static final long NODE_ID = new SecureRandom().nextInt(1024);

    // 12 бит под счетчик внутри одной миллисекунды (0..4095)
    private static final long MAX_SEQUENCE = 4095L;

    private static long lastTimestamp = -1L;
    private static long sequence = 0L;

    private TaskIdGenerator() {}

    public static synchronized long nextId() {
        long now = Instant.now().toEpochMilli() - EPOCH;

        // Защита от перевода системных часов назад
        if (now < lastTimestamp) {
            now = lastTimestamp;
        }

        if (now == lastTimestamp) {
            sequence = (sequence + 1) & MAX_SEQUENCE;
            if (sequence == 0) {
                now = ++lastTimestamp;
            }
        } else {
            sequence = 0;
            lastTimestamp = now;
        }

        return (now << 22) | (NODE_ID << 12) | sequence;
    }

    public static Instant extractCreatedAt(long id) {
        return Instant.ofEpochMilli((id >>> 22) + EPOCH);
    }
}
