package nativeintegration;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;

import storage.numeric.MarketDataBatch;
import storage.numeric.OffHeapFloatStorage;

/**
 * End-to-end integration test for Module 1's off-heap batch API and Module 3's native
 * C market-metrics function. This is a standalone Java 25 test runner with no external
 * test-framework dependency.
 */
public final class MarketDataBatchIntegrationTest {

    private static final long BYTES_PER_OBSERVATION = 32L;
    private static final long STORAGE_CAPACITY = 4L;
    private static final float FLOAT_TOLERANCE = 0.000001f;

    private MarketDataBatchIntegrationTest() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            throw new IllegalArgumentException(
                    "Usage: MarketDataBatchIntegrationTest <absolute-path-to-panama_native.dll>"
            );
        }

        Path dllPath = Path.of(args[0]).toAbsolutePath().normalize();

        // Both arenas are confined and all storage/native processing below happens
        // synchronously on this main thread, which owns the Module 1 allocation.
        try (Arena marketDataArena = Arena.ofConfined();
             NativeLibrary nativeLibrary = new NativeLibrary(dllPath)) {

            long allocationBytes = Math.multiplyExact(
                    STORAGE_CAPACITY,
                    BYTES_PER_OBSERVATION
            );
            MemorySegment backingMemory = marketDataArena.allocate(allocationBytes, 64L);
            OffHeapFloatStorage storage = new OffHeapFloatStorage(backingMemory);

            // Insert six observations into a four-slot ring. Sequences 0 and 1 are
            // overwritten; retained sequences 2..5 occupy two physical regions.
            storage.insert(1_000L, 100.0f, 101.0f, 10L, 12L);   // sequence 0
            storage.insert(1_001L, 101.0f, 102.5f, 11L, 13L);   // sequence 1
            storage.insert(1_002L, 50.0f, 51.0f, 20L, 22L);     // sequence 2
            storage.insert(1_003L, 2_450.0f, 2_451.0f, 30L, 32L); // sequence 3
            storage.insert(1_004L, 99.0f, 100.0f, 40L, 42L);    // sequence 4
            storage.insert(1_005L, 10.0f, 12.0f, 50L, 52L);     // sequence 5

            check(storage.getOldestSequence() == 2L,
                    "Expected oldest retained sequence to be 2.");
            check(storage.getStoredCount() == STORAGE_CAPACITY,
                    "Expected storage to retain four observations.");

            NativeMathService mathService = new NativeMathService(nativeLibrary);
            MarketDataBatchProcessor processor = new MarketDataBatchProcessor(mathService);

            // The first returned batch ends at the physical ring boundary (sequences 2,3).
            MarketDataBatch firstBatch = storage.readContiguousBatch(2L, 4L)
                    .orElseThrow(() -> new AssertionError("First contiguous batch is missing."));
            verifyBatch(
                    processor,
                    firstBatch,
                    2L,
                    new float[]{1.0f, 1.0f},
                    new float[]{50.5f, 2_450.5f}
            );

            // The next batch starts at physical slot zero (sequences 4,5).
            MarketDataBatch secondBatch = storage.readContiguousBatch(4L, 4L)
                    .orElseThrow(() -> new AssertionError("Second contiguous batch is missing."));
            verifyBatch(
                    processor,
                    secondBatch,
                    4L,
                    new float[]{1.0f, 2.0f},
                    new float[]{99.5f, 11.0f}
            );

            // Both source batches remain readable after the independent output arenas close.
            check(firstBatch.bidAt(0L) == 50.0f,
                    "Module 1 input bid data changed after first processing.");
            check(secondBatch.askAt(1L) == 12.0f,
                    "Module 1 input ask data changed after second processing.");
        }

        System.out.println("PASS: Module 1 -> Module 3 integration (2 contiguous batches, ring wrap verified).");
    }

    private static void verifyBatch(
            MarketDataBatchProcessor processor,
            MarketDataBatch batch,
            long expectedFirstSequence,
            float[] expectedSpreads,
            float[] expectedMidPrices
    ) {
        check(batch.firstSequence() == expectedFirstSequence,
                "Unexpected batch firstSequence.");
        check(batch.elementCount() == expectedSpreads.length,
                "Unexpected batch elementCount.");
        check(expectedSpreads.length == expectedMidPrices.length,
                "Test expected arrays must have equal lengths.");

        float[] originalBids = new float[Math.toIntExact(batch.elementCount())];
        float[] originalAsks = new float[Math.toIntExact(batch.elementCount())];
        for (int i = 0; i < originalBids.length; i++) {
            originalBids[i] = batch.bidAt(i);
            originalAsks[i] = batch.askAt(i);
        }

        MarketDataBatchProcessor.BatchResult result = processor.process(batch);
        try (result) {
            check(result.firstSequence() == expectedFirstSequence,
                    "Result firstSequence does not match its input batch.");
            check(result.elementCount() == expectedSpreads.length,
                    "Result elementCount does not match its input batch.");
            check(result.spreads().isNative() && result.midPrices().isNative(),
                    "Output buffers must be native memory segments.");
            check(result.spreads().isReadOnly() && result.midPrices().isReadOnly(),
                    "Exposed output buffers must be read-only.");

            for (int i = 0; i < expectedSpreads.length; i++) {
                assertNear("spread[" + i + "]", expectedSpreads[i], result.spreadAt(i));
                assertNear("midPrice[" + i + "]", expectedMidPrices[i], result.midPriceAt(i));

                check(batch.bidAt(i) == originalBids[i],
                        "Native processing modified bid input at index " + i + ".");
                check(batch.askAt(i) == originalAsks[i],
                        "Native processing modified ask input at index " + i + ".");
            }
        }

        boolean closedResultRejected = false;
        try {
            result.spreadAt(0L);
        } catch (IllegalStateException expected) {
            closedResultRejected = true;
        }
        check(closedResultRejected,
                "Accessing output after closing BatchResult must fail.");
    }

    private static void assertNear(String name, float expected, float actual) {
        if (!Float.isFinite(actual) || Math.abs(expected - actual) > FLOAT_TOLERANCE) {
            throw new AssertionError(
                    name + ": expected " + expected + " but received " + actual
            );
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}