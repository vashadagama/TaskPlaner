package app.instruments;

import java.security.SecureRandom;
import java.time.Instant;

public final class TaskIdGenerator {
    // Точка отсчета
    private static final long EPOCH = 1767225600000L;

    // 10 бит случайный id
    private static final long NODE_ID = new SecureRandom().nextInt(1024);

    // 12 бит внутри 1мс
    private static final long MAX_SEQUENCE = 4095L;

    private static long lastTimestamp = -1L;
    private static long sequence = 0L;

    private TaskIdGenerator() {}

    public static synchronized long nextId() {
        long now = Instant.now().toEpochMilli() - EPOCH;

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
