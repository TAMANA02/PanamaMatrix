package storage.numeric;

import java.lang.foreign.Arena;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MultiConsumerSequenceTrackingTest {

    @Test
    void slowestConsumerControlsMemoryReuse() {
        try (Arena arena = Arena.ofConfined()) {
            OffHeapFloatStorage storage =
                    new OffHeapFloatStorage(arena.allocate(4L * 32L, 8L));

            ConsumerRegistration vector =
                    storage.registerConsumer("Vector API");
            ConsumerRegistration nativeMath =
                    storage.registerConsumer("Native Maths");

            insert(storage, 4);

            MarketDataBatch vectorBatch =
                    storage.readNextBatch(vector, 2).orElseThrow();

            assertEquals(0L, vectorBatch.firstSequence());
            assertEquals(2L, vectorBatch.elementCount());

            storage.acknowledge(vector, 2L);

            assertEquals(2L, vector.nextSequence());
            assertEquals(0L, nativeMath.nextSequence());
            assertEquals(0L, storage.getMinimumConsumerSequence());

            /*
             * The native consumer is still at zero. All four slots are
             * protected, so the producer must not overwrite sequence zero.
             */
            assertThrows(
                    IllegalStateException.class,
                    () -> insertOne(storage, 4L)
            );

            MarketDataBatch nativeBatch =
                    storage.readNextBatch(nativeMath, 3).orElseThrow();

            assertEquals(0L, nativeBatch.firstSequence());
            assertEquals(3L, nativeBatch.elementCount());

            storage.acknowledge(nativeMath, 1L);

            // Minimum cursor is now one; sequence four can safely reuse slot zero.
            assertEquals(1L, storage.getMinimumConsumerSequence());
            insertOne(storage, 4L);

            assertEquals(5L, storage.getPublishedSequence());
            assertEquals(1L, storage.getOldestSequence());
        }
    }

    @Test
    void deregisteringSlowConsumerRemovesItsRetentionGate() {
        try (Arena arena = Arena.ofConfined()) {
            OffHeapFloatStorage storage =
                    new OffHeapFloatStorage(arena.allocate(4L * 32L, 8L));

            ConsumerRegistration fast =
                    storage.registerConsumer("Fast");
            ConsumerRegistration slow =
                    storage.registerConsumer("Slow");

            insert(storage, 4);
            storage.acknowledge(fast, 4L);

            assertEquals(0L, storage.getMinimumConsumerSequence());

            storage.deregisterConsumer(slow);

            assertEquals(1, storage.getRegisteredConsumerCount());
            assertEquals(4L, storage.getMinimumConsumerSequence());

            // The remaining consumer has acknowledged all four records.
            insertOne(storage, 4L);
            assertEquals(5L, storage.getPublishedSequence());

            assertThrows(
                    IllegalStateException.class,
                    () -> storage.readNextBatch(slow, 1L)
            );

            storage.deregisterConsumer(fast);
            assertEquals(0, storage.getRegisteredConsumerCount());
        }
    }

    @Test
    void eachConsumerReceivesItsOwnNextBatch() {
        try (Arena arena = Arena.ofConfined()) {
            OffHeapFloatStorage storage =
                    new OffHeapFloatStorage(arena.allocate(8L * 32L, 8L));

            ConsumerRegistration first =
                    storage.registerConsumer("First");
            ConsumerRegistration second =
                    storage.registerConsumer("Second");

            insert(storage, 5);

            MarketDataBatch firstBatch =
                    storage.readNextBatch(first, 2).orElseThrow();

            storage.acknowledge(
                    first,
                    firstBatch.firstSequence() + firstBatch.elementCount()
            );

            MarketDataBatch secondBatch =
                    storage.readNextBatch(second, 4).orElseThrow();

            assertEquals(0L, secondBatch.firstSequence());
            assertEquals(4L, secondBatch.elementCount());
            assertEquals(2L, first.nextSequence());
            assertEquals(0L, second.nextSequence());

            Optional<MarketDataBatch> firstNext =
                    storage.readNextBatch(first, 4);

            assertTrue(firstNext.isPresent());
            assertEquals(2L, firstNext.get().firstSequence());
            assertEquals(3L, firstNext.get().elementCount());
        }
    }

    private static void insert(OffHeapFloatStorage storage, int count) {
        for (int i = 0; i < count; i++) {
            insertOne(storage, i);
        }
    }

    private static void insertOne(
            OffHeapFloatStorage storage,
            long timestamp
    ) {
        storage.insert(
                timestamp,
                100.0f + timestamp,
                100.5f + timestamp,
                10L,
                12L
        );
    }
}
