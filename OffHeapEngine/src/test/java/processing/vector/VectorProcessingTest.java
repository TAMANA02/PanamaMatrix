
package processing.vector;

import memory.OffHeapMemoryAllocation;
import org.junit.jupiter.api.Test;
import storage.numeric.OffHeapFloatStorage;

import java.lang.foreign.Arena;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class VectorProcessingTest {

    private static final int TEST_TICKS = 10;

    private static final float[] BIDS = {
            100.0f, 101.0f, 102.0f, 103.0f, 104.5f,
            105.0f, 106.0f, 107.0f, 108.5f, 109.0f
    };

    private static final float[] ASKS = {
            100.5f, 101.8f, 102.4f, 104.0f, 105.0f,
            106.2f, 106.8f, 108.0f, 109.0f, 110.5f
    };

    @Test
    void testCompleteVectorProcessingFlow() {

        try (OffHeapMemoryAllocation allocation =
                     new OffHeapMemoryAllocation()) {

            allocation.allocateMemory();

            OffHeapFloatStorage storage =
                    new OffHeapFloatStorage(
                            allocation.getAllocatedSegment()
                    );

            // 1. Insert test data
            insertTestData(storage);

            assertEquals(TEST_TICKS, storage.getStoredCount());
            assertEquals(TEST_TICKS, storage.getTotalWritten());

            // 2. Test sequence-based reading
            for (int i = 0; i < TEST_TICKS; i++) {
                assertTrue(storage.readBySequence(i).isPresent());
            }

            // 3. Test contiguous batch reading
            var optionalBatch =
                    storage.readContiguousBatch(0, TEST_TICKS);

            assertTrue(optionalBatch.isPresent());

            var batch = optionalBatch.orElseThrow();

            assertEquals(TEST_TICKS, batch.elementCount());

            for (int i = 0; i < TEST_TICKS; i++) {
                assertEquals(BIDS[i], batch.bidAt(i), 0.0001f);
                assertEquals(ASKS[i], batch.askAt(i), 0.0001f);
            }

            // 4. Test VectorDataService and VectorProcessor
            try (Arena outputArena = Arena.ofConfined()) {

                VectorDataService service =
                        new VectorDataService(storage, outputArena);

                ProcessedData processed =
                        service.processBatch(0, TEST_TICKS);

                // 5. Check processed metadata
                assertEquals(0, processed.firstSequence());
                assertEquals(TEST_TICKS, processed.elementCount());

                // 6. Verify calculations and accessors
                for (int i = 0; i < TEST_TICKS; i++) {

                    float expectedMid =
                            (BIDS[i] + ASKS[i]) / 2.0f;

                    float expectedSpread =
                            ASKS[i] - BIDS[i];

                    assertEquals(
                            expectedMid,
                            processed.midPriceAt(i),
                            0.0001f
                    );

                    assertEquals(
                            expectedSpread,
                            processed.spreadAt(i),
                            0.0001f
                    );
                }

                // 7. Test consumer interface
                ProcessedDataConsumer consumer = data -> {
                    assertNotNull(data);
                    assertEquals(TEST_TICKS, data.elementCount());
                };

                assertDoesNotThrow(() -> consumer.consume(processed));

                // 8. Test invalid indexes
                assertThrows(
                        IndexOutOfBoundsException.class,
                        () -> processed.midPriceAt(-1)
                );

                assertThrows(
                        IndexOutOfBoundsException.class,
                        () -> processed.midPriceAt(TEST_TICKS)
                );

                assertThrows(
                        IndexOutOfBoundsException.class,
                        () -> processed.spreadAt(-1)
                );

                assertThrows(
                        IndexOutOfBoundsException.class,
                        () -> processed.spreadAt(TEST_TICKS)
                );
            }
        }
    }

    private void insertTestData(OffHeapFloatStorage storage) {

        long timestamp = System.currentTimeMillis();

        for (int i = 0; i < TEST_TICKS; i++) {

            storage.insert(
                    timestamp + i,
                    BIDS[i],
                    ASKS[i],
                    1000L + (i * 10),
                    1200L + (i * 10)
            );
        }
    }
}
