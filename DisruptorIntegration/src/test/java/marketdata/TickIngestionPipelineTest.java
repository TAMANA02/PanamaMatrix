
package marketdata;

import org.junit.jupiter.api.Test;
import storage.numeric.OffHeapFloatStorage;

import java.lang.foreign.Arena;

import static org.junit.jupiter.api.Assertions.*;

class TickIngestionPipelineTest {

    private static float bidFor(int i) {
        return 1.0f + i * 0.01f;
    }

    private static float askFor(int i) {
        return bidFor(i) + 0.02f;
    }

    private static final class RecordingSink implements TickSink {
        final long[] timestamps;
        int count;

        RecordingSink(int capacity) {
            timestamps = new long[capacity];
        }

        @Override
        public void insert(long timestamp, float bid, float ask,
                           long bidQty, long askQty) {
            timestamps[count++] = timestamp;
        }
    }

    @Test
    void everyTickArrivesInOrder() {
        int ticks = 10_000;
        RecordingSink sink = new RecordingSink(ticks);

        try (TickIngestionPipeline pipeline =
                     new TickIngestionPipeline(sink, 1024)) {
            for (int i = 0; i < ticks; i++) {
                pipeline.publish(i + 1, bidFor(i), askFor(i), 100, 200);
            }
        }

        assertEquals(ticks, sink.count);

        for (int i = 0; i < ticks; i++) {
            assertEquals(i + 1, sink.timestamps[i]);
        }
    }

    @Test
    void realOffHeapStorageKeepsTheNewestTicksWhenCircular() {
        int capacity = 4_096;
        int ticks = 10_000;

        try (Arena arena = Arena.ofShared()) {
            OffHeapFloatStorage storage =
                    new OffHeapFloatStorage(
                            arena.allocate(32L * capacity, 64));

            try (TickIngestionPipeline pipeline =
                         new TickIngestionPipeline(storage::insert, 1024)) {

                for (int i = 0; i < ticks; i++) {
                    pipeline.publish(i + 1, bidFor(i), askFor(i), 100, 200);
                }
            }

            assertEquals(ticks, storage.getTotalWritten());
            assertEquals(capacity, storage.getStoredCount());
            assertEquals(ticks - capacity, storage.getOldestSequence());

            assertEquals(
                    ticks,
                    storage.readBySequence(ticks - 1)
                            .orElseThrow().timestamp()
            );
        }
    }
}
