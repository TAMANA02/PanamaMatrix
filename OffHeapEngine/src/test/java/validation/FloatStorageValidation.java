
package validation;

import memory.OffHeapMemoryAllocation;

import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;



import Exception.InvalidMarketDataException;
import Exception.MemoryNotAllocatedException;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import java.util.Optional;

/**
 * Validates the off-heap float storage implementation.
 *
 * Tests:
 * 1. Memory allocation and storage configuration.
 * 2. Invalid market data.
 * 3. High-volume insertion.
 * 4. Circular-buffer memory reuse.
 * 5. First and last retained observations.
 * 6. Timestamp-based retrieval.
 * 7. Data consistency.
 * 8. Direct access to float arrays.
 * 9. Invalid indexes and memory boundaries.
 * 10. Memory lifecycle.
 */
public class FloatStorageValidation {

    private static final long TOTAL_OBSERVATIONS = 10_000;

    // Smaller capacity forces circular-buffer wraparound.
    private static final long TEST_CAPACITY = 4_096;


    public static void main(String[] args) {

        System.out.println(
                "\n========== OFF-HEAP FLOAT STORAGE VALIDATION =========="
        );

        OffHeapFloatStorage storage = null;

        /*
         * MemoryAllocation owns the Arena and MemorySegment.
         * FloatStorage only uses the allocated segment.
         */
        try (OffHeapMemoryAllocation allocation =
                     new OffHeapMemoryAllocation()) {

            // Allocate automatically selected native memory.
            allocation.allocateMemory();

            // Create float storage over the same allocation.
            storage = new OffHeapFloatStorage(
                    allocation.getAllocatedSegment()

            );

            // TEST 1: Configuration and memory verification.
            validateConfiguration(allocation, storage);

            // TEST 2: Invalid market data.
            validateInvalidMarketData(storage);

            // TEST 3: Generate and insert 10,000 observations.
            validateHighVolumeInsertion(storage);

            // TEST 4: Verify circular-buffer overwrite.
            validateCircularBuffer(storage);

            // TEST 5: Read the oldest and newest records.
            validateFirstAndLast(storage);

            // TEST 6: Find records using timestamps.
            validateTimestampLookup(storage);

            // TEST 7: Verify all retained data.
            validateDataConsistency(storage);

            // TEST 8: Verify separate float memory regions.
            validateFloatRegions(storage);

            // TEST 9: Invalid indexes and boundaries.
            validateInvalidIndexes(storage);

            // TEST 10: Validate float region boundaries.
            validateFloatRegionBoundaries(storage);

        } finally {

            /*
             * Closing the allocator releases the native memory.
             * Storage itself does not own or close the Arena.
             */
        }

        // The try-with-resources block has closed the Arena.
        // Access through the storage object must now fail.

        if (storage != null) {

            OffHeapFloatStorage finalStorage = storage;
            expectThrows(
                    MemoryNotAllocatedException.class,
                    () -> finalStorage.read(0),
                    "Reading after native memory release"
            );
        }

        System.out.println("\n================================================");

        System.out.println(
                "ALL FLOAT STORAGE VALIDATION TESTS PASSED"
        );

        System.out.println("================================================");
    }


    // ==================================================
    // TEST 1: CONFIGURATION AND MEMORY ALLOCATION
    // ==================================================

    private static void validateConfiguration(
            OffHeapMemoryAllocation allocation,
            OffHeapFloatStorage storage) {

        System.out.println("\n--- TEST 1: STORAGE CONFIGURATION ---");

        long allocatedBytes =
                allocation.getAllocatedMemoryBytes();

        if (allocatedBytes <= 0) {
            throw new AssertionError(
                    "Native memory allocation is invalid."
            );
        }

        assertLong(
                allocatedBytes,
                storage.getAllocatedBytes(),
                "Storage uses the allocator's MemorySegment"
        );

        assertLong(
                allocatedBytes / 32,
                storage.getPhysicalCapacity(),
                "Physical observation capacity"
        );

        assertLong(
                TEST_CAPACITY,
                storage.getCapacity(),
                "Active retention capacity"
        );

        assertLong(
                TEST_CAPACITY * 32,
                storage.getActiveStorageBytes(),
                "Active storage region size"
        );

        System.out.println(
                "[PASS] Single native allocation verified."
        );
    }


    // ==================================================
    // TEST 2: INVALID MARKET DATA
    // ==================================================

    private static void validateInvalidMarketData(
            OffHeapFloatStorage storage) {

        System.out.println("\n--- TEST 2: INVALID MARKET DATA ---");

        expectThrows(
                InvalidMarketDataException.class,
                () -> storage.insert(
                        1000L,
                        Float.NaN,
                        100.0f,
                        100,
                        100
                ),
                "Rejecting NaN bid"
        );

        expectThrows(
                InvalidMarketDataException.class,
                () -> storage.insert(
                        1000L,
                        105.0f,
                        100.0f,
                        100,
                        100
                ),
                "Rejecting ask below bid"
        );

        expectThrows(
                InvalidMarketDataException.class,
                () -> storage.insert(
                        1000L,
                        100.0f,
                        101.0f,
                        -1,
                        100
                ),
                "Rejecting negative bid quantity"
        );

        expectThrows(
                InvalidMarketDataException.class,
                () -> storage.insert(
                        1000L,
                        100.0f,
                        101.0f,
                        100,
                        -1
                ),
                "Rejecting negative ask quantity"
        );

        assertLong(
                0,
                storage.getTotalWritten(),
                "Invalid records must not increase total count"
        );
    }


    // ==================================================
    // TEST 3: HIGH-VOLUME INSERTION
    // ==================================================

    private static void validateHighVolumeInsertion(
            OffHeapFloatStorage storage) {

        System.out.println("\n--- TEST 3: HIGH-VOLUME INSERTION ---");

        long startTime = System.nanoTime();

        DummyMarketDataGenerator.generate(
                storage,
                TOTAL_OBSERVATIONS
        );

        long elapsedTime =
                System.nanoTime() - startTime;

        assertLong(
                TOTAL_OBSERVATIONS,
                storage.getTotalWritten(),
                "Total observations written"
        );

        assertLong(
                TEST_CAPACITY,
                storage.getStoredCount(),
                "Currently retained observations"
        );

        System.out.printf(
                "Inserted observations: %d%n",
                TOTAL_OBSERVATIONS
        );

        System.out.printf(
                "Insertion time: %.3f ms%n",
                elapsedTime / 1_000_000.0
        );

        if (elapsedTime > 0) {

            double throughput =
                    TOTAL_OBSERVATIONS
                            / (elapsedTime / 1_000_000_000.0);

            System.out.printf(
                    "Insertion throughput: %.2f observations/second%n",
                    throughput
            );
        }
    }


    // ==================================================
    // TEST 4: CIRCULAR BUFFER REUSE
    // ==================================================

    private static void validateCircularBuffer(
            OffHeapFloatStorage storage) {

        System.out.println("\n--- TEST 4: CIRCULAR BUFFER ---");

        long expectedOldest =
                TOTAL_OBSERVATIONS - TEST_CAPACITY;

        assertLong(
                5904,
                expectedOldest,
                "Expected oldest sequence"
        );

        assertLong(
                5904,
                storage.getOldestSequence(),
                "Actual oldest sequence"
        );

        assertLong(
                9999,
                storage.getNewestSequence(),
                "Newest sequence"
        );

        assertLong(
                TEST_CAPACITY,
                storage.getStoredCount(),
                "Retained observation count"
        );

        System.out.println(
                "[PASS] Circular-buffer overwrite verified."
        );
    }


    // ==================================================
    // TEST 5: FIRST AND LAST RETAINED OBSERVATIONS
    // ==================================================

    private static void validateFirstAndLast(
            OffHeapFloatStorage storage) {

        System.out.println(
                "\n--- TEST 5: FIRST AND LAST OBSERVATIONS ---"
        );

        long oldestSequence = storage.getOldestSequence();

        StoredMarketData expectedFirst =
                DummyMarketDataGenerator.create(oldestSequence);

        StoredMarketData actualFirst =
                storage.read(0);

        assertDataEquals(
                expectedFirst,
                actualFirst,
                "Oldest retained observation"
        );


        long lastIndex = storage.getStoredCount() - 1;

        StoredMarketData expectedLast =
                DummyMarketDataGenerator.create(
                        storage.getNewestSequence()
                );

        StoredMarketData actualLast =
                storage.read(lastIndex);

        assertDataEquals(
                expectedLast,
                actualLast,
                "Newest retained observation"
        );
    }


    // ==================================================
    // TEST 6: TIMESTAMP LOOKUP
    // ==================================================

    private static void validateTimestampLookup(
            OffHeapFloatStorage storage) {

        System.out.println("\n--- TEST 6: TIMESTAMP LOOKUP ---");

        // Sequence 7500 should still be retained.
        long existingTimestamp =
                DummyMarketDataGenerator.timestampFor(7500);

        Optional<StoredMarketData> found =
                storage.findByTimestamp(existingTimestamp);

        if (found.isEmpty()) {

            throw new AssertionError(
                    "Existing timestamp was not found."
            );
        }

        assertDataEquals(
                DummyMarketDataGenerator.create(7500),
                found.get(),
                "Retrieval using timestamp 7500"
        );


        // Sequence 100 was overwritten by the circular buffer.
        long oldTimestamp =
                DummyMarketDataGenerator.timestampFor(100);

        Optional<StoredMarketData> removed =
                storage.findByTimestamp(oldTimestamp);

        if (removed.isPresent()) {

            throw new AssertionError(
                    "Overwritten timestamp should not be accessible."
            );
        }

        System.out.println(
                "[PASS] Overwritten timestamp is no longer accessible."
        );


        // Unknown timestamp should also return an empty result.
        Optional<StoredMarketData> missing =
                storage.findByTimestamp(999L);

        if (missing.isPresent()) {

            throw new AssertionError(
                    "Nonexistent timestamp was unexpectedly found."
            );
        }

        System.out.println(
                "[PASS] Nonexistent timestamp handled correctly."
        );
    }


    // ==================================================
    // TEST 7: DATA CONSISTENCY
    // ==================================================

    private static void validateDataConsistency(
            OffHeapFloatStorage storage) {

        System.out.println("\n--- TEST 7: DATA CONSISTENCY ---");

        long oldestSequence =
                storage.getOldestSequence();

        long previousTimestamp = Long.MIN_VALUE;

        for (long index = 0;
             index < storage.getStoredCount();
             index++) {

            long expectedSequence = oldestSequence + index;

            StoredMarketData expected =
                    DummyMarketDataGenerator.create(
                            expectedSequence
                    );

            StoredMarketData actual =
                    storage.read(index);

            if (!expected.equals(actual)) {

                throw new AssertionError(
                        "Data mismatch at logical index " + index
                                + "\nExpected: " + expected
                                + "\nActual: " + actual
                );
            }

            // Ensure that retained observations remain chronological.
            if (actual.timestamp() <= previousTimestamp) {

                throw new AssertionError(
                        "Timestamp order violation at index " + index
                );
            }

            previousTimestamp = actual.timestamp();
        }

        System.out.println(
                "[PASS] All " + storage.getStoredCount()
                        + " observations match expected data."
        );

        System.out.println(
                "[PASS] Chronological insertion order preserved."
        );
    }


    // ==================================================
    // TEST 8: DIRECT FLOAT REGION VALIDATION
    // ==================================================

    private static void validateFloatRegions(
            OffHeapFloatStorage storage) {

        System.out.println("\n--- TEST 8: FLOAT REGION VALIDATION ---");

        MemorySegment bidRegion =
                storage.getBidPricesView();

        MemorySegment askRegion =
                storage.getAskPricesView();

        // Each float region contains capacity × 4 bytes.
        long expectedRegionSize =
                storage.getCapacity() * Float.BYTES;

        assertLong(
                expectedRegionSize,
                bidRegion.byteSize(),
                "Bid float region size"
        );

        assertLong(
                expectedRegionSize,
                askRegion.byteSize(),
                "Ask float region size"
        );


        // Find the physical slot of the oldest retained record.
        long oldestSequence =
                storage.getOldestSequence();

        long oldestSlot =
                oldestSequence % storage.getCapacity();


        // Read the values directly from their float regions.
        float actualBid = bidRegion.getAtIndex(
                ValueLayout.JAVA_FLOAT,
                oldestSlot
        );

        float actualAsk = askRegion.getAtIndex(
                ValueLayout.JAVA_FLOAT,
                oldestSlot
        );


        StoredMarketData expected =
                DummyMarketDataGenerator.create(oldestSequence);

        assertFloat(
                expected.bid(),
                actualBid,
                "Direct bid float-region retrieval"
        );

        assertFloat(
                expected.ask(),
                actualAsk,
                "Direct ask float-region retrieval"
        );

        System.out.println(
                "[PASS] Bid and ask are stored in separate contiguous regions."
        );
    }


    // ==================================================
    // TEST 9: INVALID INDEXES
    // ==================================================

    private static void validateInvalidIndexes(
            OffHeapFloatStorage storage) {

        System.out.println("\n--- TEST 9: INVALID INDEXES ---");

        expectThrows(
                IndexOutOfBoundsException.class,
                () -> storage.read(-1),
                "Negative logical index"
        );

        expectThrows(
                IndexOutOfBoundsException.class,
                () -> storage.read(storage.getStoredCount()),
                "Index equal to retained count"
        );

        expectThrows(
                IndexOutOfBoundsException.class,
                () -> storage.read(Long.MAX_VALUE),
                "Extremely large logical index"
        );
    }


    // ==================================================
    // TEST 10: FLOAT REGION BOUNDARIES
    // ==================================================

    private static void validateFloatRegionBoundaries(
            OffHeapFloatStorage storage) {

        System.out.println(
                "\n--- TEST 10: FLOAT REGION BOUNDARIES ---"
        );

        MemorySegment bidRegion =
                storage.getBidPricesView();

        MemorySegment askRegion =
                storage.getAskPricesView();

        long capacity = storage.getCapacity();

        // Reading the first element should be valid.
        float firstBid = bidRegion.getAtIndex(
                ValueLayout.JAVA_FLOAT,
                0
        );

        System.out.println(
                "[PASS] First bid element retrieved: " + firstBid
        );

        // Reading exactly at capacity must be rejected.
        expectThrows(
                IndexOutOfBoundsException.class,
                () -> bidRegion.getAtIndex(
                        ValueLayout.JAVA_FLOAT,
                        capacity
                ),
                "Bid region boundary"
        );

        expectThrows(
                IndexOutOfBoundsException.class,
                () -> askRegion.getAtIndex(
                        ValueLayout.JAVA_FLOAT,
                        capacity
                ),
                "Ask region boundary"
        );
    }


    // ==================================================
    // ASSERTION HELPERS
    // ==================================================

    private static void assertLong(
            long expected,
            long actual,
            String description) {

        if (expected != actual) {

            throw new AssertionError(
                    description
                            + " mismatch. Expected: "
                            + expected
                            + ", actual: " + actual
            );
        }

        System.out.println(
                "[PASS] " + description + ": " + actual
        );
    }


    private static void assertFloat(
            float expected,
            float actual,
            String description) {

        if (Float.floatToIntBits(expected) !=
                Float.floatToIntBits(actual)) {

            throw new AssertionError(
                    description
                            + " mismatch. Expected: "
                            + expected
                            + ", actual: " + actual
            );
        }

        System.out.println(
                "[PASS] " + description
        );
    }


    private static void assertDataEquals(
            StoredMarketData expected,
            StoredMarketData actual,
            String description) {

        if (!expected.equals(actual)) {

            throw new AssertionError(
                    description
                            + " mismatch."
                            + "\nExpected: " + expected
                            + "\nActual: " + actual
            );
        }

        System.out.println("[PASS] " + description);
    }


    private static void expectThrows(
            Class<? extends RuntimeException> expectedType,
            Runnable operation,
            String description) {

        try {

            operation.run();

        } catch (RuntimeException actual) {

            if (expectedType.isInstance(actual)) {

                System.out.println(
                        "[PASS] " + description
                                + " -> "
                                + actual.getClass().getSimpleName()
                );

                return;
            }

            throw new AssertionError(
                    description
                            + " expected "
                            + expectedType.getSimpleName()
                            + " but received "
                            + actual.getClass().getSimpleName(),
                    actual
            );
        }

        throw new AssertionError(
                description
                        + " did not throw "
                        + expectedType.getSimpleName()
        );
    }
}
