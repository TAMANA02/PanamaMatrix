package nativeintegration;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Standalone Java 25 FFM runtime test harness for Module 3 ({@code NativeCIntegration}).
 *
 * <p>Uses only standard Java 25 APIs (no JUnit or external test libraries) to load the compiled
 * {@code panama_native.dll}, exercise {@link NativeLibrary}, {@link NativeBindings}, and
 * {@link NativeMathService}, and verify 1 positive end-to-end calculation test plus 13 negative
 * validation and memory-lifecycle tests.
 *
 * <p>Usage:
 * <pre>{@code
 * java --enable-native-access=ALL-UNNAMED -cp <classes-dir> \
 *     nativeintegration.NativeIntegrationRuntimeTest <absolute-path-to-panama_native.dll>
 * }</pre>
 */
public final class NativeIntegrationRuntimeTest {

    private static final float FLOAT_TOLERANCE = 1e-6f;

    private static final float[] POSITIVE_BIDS = {100.0f, 101.5f, 50.0f, 2450.0f};
    private static final float[] POSITIVE_ASKS = {101.0f, 103.0f, 51.0f, 2450.5f};
    private static final float[] EXPECTED_SPREADS = {1.0f, 1.5f, 1.0f, 0.5f};
    private static final float[] EXPECTED_MID_PRICES = {100.5f, 102.25f, 50.5f, 2450.25f};

    private NativeIntegrationRuntimeTest() {
    }

    // =========================================================================
    // Main Test Runner
    // =========================================================================

    public static void main(String[] args) {
        if (args == null || args.length != 1 || args[0] == null || args[0].isBlank()) {
            System.err.println(
                    "ERROR: Missing required argument: <absolute-path-to-panama_native.dll>"
            );
            System.err.println(
                    "Usage: java --enable-native-access=ALL-UNNAMED -cp <classes-dir> "
                            + NativeIntegrationRuntimeTest.class.getName()
                            + " <absolute-path-to-panama_native.dll>"
            );
            System.exit(1);
            return;
        }

        Path dllPath = Path.of(args[0]);
        if (!dllPath.isAbsolute()) {
            System.err.println("ERROR: DLL path must be absolute, but got: " + args[0]);
            System.exit(1);
            return;
        }
        if (!Files.isRegularFile(dllPath)) {
            System.err.println("ERROR: DLL file does not exist or is not a regular file: " + dllPath);
            System.exit(1);
            return;
        }

        System.out.println("=== Module 3 (NativeCIntegration) Java 25 FFM Runtime Test Suite ===");
        System.out.println("DLL Path: " + dllPath);
        System.out.println();

        TestRunner runner = new TestRunner();

        // Positive end-to-end test (1)
        runner.run(
                "Positive: End-to-end native market metrics calculation",
                () -> testPositiveEndToEndCalculation(dllPath)
        );

        // Negative validation tests (1..7, 9..12) and memory lifecycle tests (8, 13)
        runner.run(
                "Negative 01: Zero element count throws IllegalArgumentException",
                () -> testZeroElementCount(dllPath)
        );
        runner.run(
                "Negative 02: Negative element count throws IllegalArgumentException",
                () -> testNegativeElementCount(dllPath)
        );
        runner.run(
                "Negative 03: Undersized bid buffer throws IllegalArgumentException",
                () -> testUndersizedBidBuffer(dllPath)
        );
        runner.run(
                "Negative 04: Undersized ask buffer throws IllegalArgumentException",
                () -> testUndersizedAskBuffer(dllPath)
        );
        runner.run(
                "Negative 05: Undersized output buffer throws IllegalArgumentException",
                () -> testUndersizedOutputBuffer(dllPath)
        );
        runner.run(
                "Negative 06: Read-only output buffer throws IllegalArgumentException",
                () -> testReadOnlyOutputBuffer(dllPath)
        );
        runner.run(
                "Negative 07: Heap-backed input segment throws IllegalArgumentException",
                () -> testHeapBackedInputSegment(dllPath)
        );
        runner.run(
                "Negative 08: Released input segment throws IllegalStateException",
                () -> testReleasedInputSegment(dllPath)
        );
        runner.run(
                "Negative 09: Overlapping input and output buffers throws IllegalArgumentException",
                () -> testOverlappingInputAndOutputBuffers(dllPath)
        );
        runner.run(
                "Negative 10: NaN market data throws IllegalArgumentException (status -3)",
                () -> testNanMarketData(dllPath)
        );
        runner.run(
                "Negative 11: Ask price lower than bid throws IllegalArgumentException (status -4)",
                () -> testAskLowerThanBid(dllPath)
        );
        runner.run(
                "Negative 12: Invalid later input element rejects call and leaves outputs unchanged",
                () -> testInvalidLaterElementLeavesOutputsUnchanged(dllPath)
        );
        runner.run(
                "Negative 13: Calculation after native library closure throws IllegalStateException",
                () -> testCalculationAfterNativeLibraryClosure(dllPath)
        );

        printSummary(runner);
        if (runner.failedCount() > 0) {
            System.exit(1);
        }
    }

    // =========================================================================
    // Positive Calculation Test
    // =========================================================================

    private static void testPositiveEndToEndCalculation(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeBindings bindings = new NativeBindings(library);
            NativeMathService mathService = new NativeMathService(bindings);

            MemorySegment bidSegment = allocateAndWriteFloats(arena, POSITIVE_BIDS);
            MemorySegment askSegment = allocateAndWriteFloats(arena, POSITIVE_ASKS);
            MemorySegment spreadsSegment = allocateFloatBuffer(arena, POSITIVE_BIDS.length);
            MemorySegment midPricesSegment = allocateFloatBuffer(arena, POSITIVE_BIDS.length);

            mathService.calculateMarketMetrics(
                    bidSegment,
                    askSegment,
                    spreadsSegment,
                    midPricesSegment,
                    POSITIVE_BIDS.length
            );

            float[] actualSpreads = readFloats(spreadsSegment, POSITIVE_BIDS.length);
            float[] actualMidPrices = readFloats(midPricesSegment, POSITIVE_BIDS.length);
            float[] actualBidsAfter = readFloats(bidSegment, POSITIVE_BIDS.length);
            float[] actualAsksAfter = readFloats(askSegment, POSITIVE_ASKS.length);

            System.out.println("  Actual spreads:    " + Arrays.toString(actualSpreads));
            System.out.println("  Actual mid-prices: " + Arrays.toString(actualMidPrices));

            assertFloatArrayEquals(
                    "spreads",
                    EXPECTED_SPREADS,
                    actualSpreads,
                    FLOAT_TOLERANCE
            );
            assertFloatArrayEquals(
                    "midPrices",
                    EXPECTED_MID_PRICES,
                    actualMidPrices,
                    FLOAT_TOLERANCE
            );

            // Confirm input buffers remain unmodified after native call.
            assertFloatArrayEquals("bidPrices unchanged", POSITIVE_BIDS, actualBidsAfter, 0.0f);
            assertFloatArrayEquals("askPrices unchanged", POSITIVE_ASKS, actualAsksAfter, 0.0f);
        }
    }

    // =========================================================================
    // Negative Validation Tests
    // =========================================================================

    private static void testZeroElementCount(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment bid = allocateAndWriteFloats(arena, POSITIVE_BIDS);
            MemorySegment ask = allocateAndWriteFloats(arena, POSITIVE_ASKS);
            MemorySegment spreads = allocateFloatBuffer(arena, POSITIVE_BIDS.length);
            MemorySegment midPrices = allocateFloatBuffer(arena, POSITIVE_BIDS.length);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(bid, ask, spreads, midPrices, 0L),
                    "Expected IllegalArgumentException for zero elementCount"
            );
        }
    }

    private static void testNegativeElementCount(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment bid = allocateAndWriteFloats(arena, POSITIVE_BIDS);
            MemorySegment ask = allocateAndWriteFloats(arena, POSITIVE_ASKS);
            MemorySegment spreads = allocateFloatBuffer(arena, POSITIVE_BIDS.length);
            MemorySegment midPrices = allocateFloatBuffer(arena, POSITIVE_BIDS.length);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(bid, ask, spreads, midPrices, -4L),
                    "Expected IllegalArgumentException for negative elementCount"
            );
        }
    }

    private static void testUndersizedBidBuffer(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment undersizedBid = allocateFloatBuffer(arena, 3);
            MemorySegment ask = allocateAndWriteFloats(arena, POSITIVE_ASKS);
            MemorySegment spreads = allocateFloatBuffer(arena, 4);
            MemorySegment midPrices = allocateFloatBuffer(arena, 4);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(
                            undersizedBid, ask, spreads, midPrices, 4L
                    ),
                    "Expected IllegalArgumentException for undersized bid buffer"
            );
        }
    }

    private static void testUndersizedAskBuffer(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment bid = allocateAndWriteFloats(arena, POSITIVE_BIDS);
            MemorySegment undersizedAsk = allocateFloatBuffer(arena, 3);
            MemorySegment spreads = allocateFloatBuffer(arena, 4);
            MemorySegment midPrices = allocateFloatBuffer(arena, 4);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(
                            bid, undersizedAsk, spreads, midPrices, 4L
                    ),
                    "Expected IllegalArgumentException for undersized ask buffer"
            );
        }
    }

    private static void testUndersizedOutputBuffer(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment bid = allocateAndWriteFloats(arena, POSITIVE_BIDS);
            MemorySegment ask = allocateAndWriteFloats(arena, POSITIVE_ASKS);
            MemorySegment undersizedSpreads = allocateFloatBuffer(arena, 3);
            MemorySegment fullMidPrices = allocateFloatBuffer(arena, 4);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(
                            bid, ask, undersizedSpreads, fullMidPrices, 4L
                    ),
                    "Expected IllegalArgumentException for undersized spreads output buffer"
            );

            MemorySegment fullSpreads = allocateFloatBuffer(arena, 4);
            MemorySegment undersizedMidPrices = allocateFloatBuffer(arena, 3);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(
                            bid, ask, fullSpreads, undersizedMidPrices, 4L
                    ),
                    "Expected IllegalArgumentException for undersized midPrices output buffer"
            );
        }
    }

    private static void testReadOnlyOutputBuffer(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment bid = allocateAndWriteFloats(arena, POSITIVE_BIDS);
            MemorySegment ask = allocateAndWriteFloats(arena, POSITIVE_ASKS);
            MemorySegment readOnlySpreads = allocateFloatBuffer(arena, 4).asReadOnly();
            MemorySegment midPrices = allocateFloatBuffer(arena, 4);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(
                            bid, ask, readOnlySpreads, midPrices, 4L
                    ),
                    "Expected IllegalArgumentException for read-only spreads output buffer"
            );
        }
    }

    private static void testHeapBackedInputSegment(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment heapBid = MemorySegment.ofArray(POSITIVE_BIDS);
            MemorySegment ask = allocateAndWriteFloats(arena, POSITIVE_ASKS);
            MemorySegment spreads = allocateFloatBuffer(arena, POSITIVE_BIDS.length);
            MemorySegment midPrices = allocateFloatBuffer(arena, POSITIVE_BIDS.length);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(
                            heapBid, ask, spreads, midPrices, POSITIVE_BIDS.length
                    ),
                    "Expected IllegalArgumentException for heap-backed input segment"
            );
        }
    }

    private static void testOverlappingInputAndOutputBuffers(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);

            // Single native allocation of 8 floats:
            //   bid     = [0..16) bytes
            //   spreads = [8..24) bytes (overlaps bid over [8..16))
            MemorySegment sharedBlock = allocateFloatBuffer(arena, 8);
            MemorySegment bid = sharedBlock.asSlice(0, 4L * Float.BYTES);
            writeFloats(bid, POSITIVE_BIDS);
            MemorySegment overlappingSpreads = sharedBlock.asSlice(2L * Float.BYTES, 4L * Float.BYTES);

            MemorySegment ask = allocateAndWriteFloats(arena, POSITIVE_ASKS);
            MemorySegment midPrices = allocateFloatBuffer(arena, 4);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(
                            bid, ask, overlappingSpreads, midPrices, 4L
                    ),
                    "Expected IllegalArgumentException for overlapping input and output buffers"
            );
        }
    }

    private static void testNanMarketData(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment bid = allocateAndWriteFloats(
                    arena, new float[]{100.0f, Float.NaN, 50.0f, 2450.0f}
            );
            MemorySegment ask = allocateAndWriteFloats(arena, POSITIVE_ASKS);
            MemorySegment spreads = allocateFloatBuffer(arena, 4);
            MemorySegment midPrices = allocateFloatBuffer(arena, 4);

            IllegalArgumentException ex = assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(bid, ask, spreads, midPrices, 4L),
                    "Expected IllegalArgumentException for NaN market data"
            );
            assertMessageContains(
                    ex.getMessage(),
                    "status " + NativeMathService.STATUS_NON_FINITE_PRICE,
                    "Expected native non-finite price status (-3)"
            );
        }
    }

    private static void testAskLowerThanBid(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena arena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment bid = allocateAndWriteFloats(
                    arena, new float[]{102.0f, 101.5f, 50.0f, 2450.0f}
            );
            MemorySegment ask = allocateAndWriteFloats(
                    arena, new float[]{101.0f, 103.0f, 51.0f, 2450.5f}
            );
            MemorySegment spreads = allocateFloatBuffer(arena, 4);
            MemorySegment midPrices = allocateFloatBuffer(arena, 4);

            IllegalArgumentException ex = assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(bid, ask, spreads, midPrices, 4L),
                    "Expected IllegalArgumentException when ask price is lower than bid"
            );
            assertMessageContains(
                    ex.getMessage(),
                    "status " + NativeMathService.STATUS_INVALID_PRICE,
                    "Expected native invalid price status (-4)"
            );
        }
    }

    private static void testInvalidLaterElementLeavesOutputsUnchanged(Path dllPath) {
        float[] spreadSentinels = {-999.25f, -888.75f, -777.5f, -666.125f};
        float[] midPriceSentinels = {-111.5f, -222.25f, -333.75f, -444.5f};

        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena inputArena = Arena.ofConfined();
             Arena outputArena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);

            // Elements 0..2 are valid; element 3 has ask < bid (200.0f > 199.0f).
            MemorySegment bid = allocateAndWriteFloats(
                    inputArena, new float[]{100.0f, 101.5f, 50.0f, 200.0f}
            );
            MemorySegment ask = allocateAndWriteFloats(
                    inputArena, new float[]{101.0f, 103.0f, 51.0f, 199.0f}
            );
            MemorySegment spreads = allocateAndWriteFloats(outputArena, spreadSentinels);
            MemorySegment midPrices = allocateAndWriteFloats(outputArena, midPriceSentinels);

            IllegalArgumentException ex = assertThrows(
                    IllegalArgumentException.class,
                    () -> mathService.calculateMarketMetrics(bid, ask, spreads, midPrices, 4L),
                    "Expected IllegalArgumentException for invalid market data in later element"
            );
            assertMessageContains(
                    ex.getMessage(),
                    "status " + NativeMathService.STATUS_INVALID_PRICE,
                    "Expected native invalid price status (-4)"
            );

            float[] spreadsAfter = readFloats(spreads, spreadSentinels.length);
            float[] midPricesAfter = readFloats(midPrices, midPriceSentinels.length);

            assertFloatArrayEquals(
                    "spreads sentinel values unchanged",
                    spreadSentinels,
                    spreadsAfter,
                    0.0f
            );
            assertFloatArrayEquals(
                    "midPrices sentinel values unchanged",
                    midPriceSentinels,
                    midPricesAfter,
                    0.0f
            );

            assertTrue(inputArena.scope().isAlive(), "Caller input Arena must remain alive");
            assertTrue(outputArena.scope().isAlive(), "Caller output Arena must remain alive");
        }
    }

    // =========================================================================
    // Memory Lifecycle Tests
    // =========================================================================

    private static void testReleasedInputSegment(Path dllPath) {
        try (NativeLibrary library = new NativeLibrary(dllPath);
             Arena outputArena = Arena.ofConfined()) {

            NativeMathService mathService = createService(library);
            MemorySegment releasedBid;
            try (Arena releasedInputArena = Arena.ofConfined()) {
                releasedBid = allocateAndWriteFloats(releasedInputArena, POSITIVE_BIDS);
            }

            MemorySegment ask = allocateAndWriteFloats(outputArena, POSITIVE_ASKS);
            MemorySegment spreads = allocateFloatBuffer(outputArena, POSITIVE_BIDS.length);
            MemorySegment midPrices = allocateFloatBuffer(outputArena, POSITIVE_BIDS.length);

            assertThrows(
                    IllegalStateException.class,
                    () -> mathService.calculateMarketMetrics(
                            releasedBid, ask, spreads, midPrices, POSITIVE_BIDS.length
                    ),
                    "Expected IllegalStateException for released input MemorySegment"
            );
            assertTrue(outputArena.scope().isAlive(), "Unrelated output Arena must remain alive");
        }
    }

    private static void testCalculationAfterNativeLibraryClosure(Path dllPath) {
        NativeLibrary library = new NativeLibrary(dllPath);
        try (Arena inputArena = Arena.ofConfined();
             Arena outputArena = Arena.ofConfined()) {

            NativeBindings bindings = new NativeBindings(library);
            NativeMathService mathService = new NativeMathService(bindings);

            MemorySegment bid = allocateAndWriteFloats(inputArena, POSITIVE_BIDS);
            MemorySegment ask = allocateAndWriteFloats(inputArena, POSITIVE_ASKS);
            MemorySegment spreads = allocateFloatBuffer(outputArena, POSITIVE_BIDS.length);
            MemorySegment midPrices = allocateFloatBuffer(outputArena, POSITIVE_BIDS.length);

            library.close();
            assertTrue(library.isClosed(), "NativeLibrary.isClosed() should be true after close()");

            assertThrows(
                    IllegalStateException.class,
                    () -> mathService.calculateMarketMetrics(
                            bid, ask, spreads, midPrices, POSITIVE_BIDS.length
                    ),
                    "Expected IllegalStateException when calculating after NativeLibrary closure"
            );

            assertTrue(inputArena.scope().isAlive(), "Caller input Arena must remain alive");
            assertTrue(outputArena.scope().isAlive(), "Caller output Arena must remain alive");
        } finally {
            library.close();
        }
    }

    // =========================================================================
    // Float Assertion & Buffer Helpers
    // =========================================================================

    private static NativeMathService createService(NativeLibrary library) {
        return new NativeMathService(new NativeBindings(library));
    }

    private static MemorySegment allocateFloatBuffer(Arena arena, int elementCount) {
        return arena.allocate(ValueLayout.JAVA_FLOAT, elementCount);
    }

    private static MemorySegment allocateAndWriteFloats(Arena arena, float[] values) {
        MemorySegment segment = allocateFloatBuffer(arena, values.length);
        writeFloats(segment, values);
        return segment;
    }

    private static void writeFloats(MemorySegment segment, float[] values) {
        for (int i = 0; i < values.length; i++) {
            segment.setAtIndex(ValueLayout.JAVA_FLOAT, i, values[i]);
        }
    }

    private static float[] readFloats(MemorySegment segment, int elementCount) {
        float[] values = new float[elementCount];
        for (int i = 0; i < elementCount; i++) {
            values[i] = segment.getAtIndex(ValueLayout.JAVA_FLOAT, i);
        }
        return values;
    }

    private static void assertFloatArrayEquals(
            String label,
            float[] expected,
            float[] actual,
            float tolerance
    ) {
        if (expected.length != actual.length) {
            throw new AssertionError(
                    label + " length mismatch: expected " + expected.length
                            + " but got " + actual.length
            );
        }
        for (int i = 0; i < expected.length; i++) {
            assertFloatEquals(label + "[" + i + "]", expected[i], actual[i], tolerance);
        }
    }

    private static void assertFloatEquals(
            String label,
            float expected,
            float actual,
            float tolerance
    ) {
        if (Float.isNaN(expected) || Float.isInfinite(expected)) {
            throw new AssertionError(label + " expected value must be finite, got: " + expected);
        }
        if (Float.isNaN(actual) || Float.isInfinite(actual)) {
            throw new AssertionError(label + " was non-finite: " + actual);
        }
        float delta = Math.abs(expected - actual);
        if (delta > tolerance) {
            throw new AssertionError(
                    label + " mismatch: expected " + expected
                            + " (+/- " + tolerance + ") but got " + actual
                            + " (delta=" + delta + ")"
            );
        }
    }

    // =========================================================================
    // Exception Assertion & General Helpers
    // =========================================================================

    private static <T extends Throwable> T assertThrows(
            Class<T> expectedType,
            ThrowingRunnable action,
            String failureMessage
    ) {
        try {
            action.run();
        } catch (Throwable thrown) {
            if (expectedType.isInstance(thrown)) {
                return expectedType.cast(thrown);
            }
            AssertionError error = new AssertionError(
                    failureMessage + " — expected " + expectedType.getName()
                            + " but caught " + thrown.getClass().getName()
                            + ": " + thrown.getMessage()
            );
            error.initCause(thrown);
            throw error;
        }
        throw new AssertionError(
                failureMessage + " — expected " + expectedType.getName() + " but nothing was thrown"
        );
    }

    private static void assertTrue(boolean condition, String failureMessage) {
        if (!condition) {
            throw new AssertionError(failureMessage);
        }
    }

    private static void assertMessageContains(
            String actualMessage,
            String expectedSubstring,
            String failureMessage
    ) {
        if (actualMessage == null || !actualMessage.contains(expectedSubstring)) {
            throw new AssertionError(
                    failureMessage + " — expected message containing '" + expectedSubstring
                            + "' but got: " + actualMessage
            );
        }
    }

    // =========================================================================
    // Final Test Summary
    // =========================================================================

    private static void printSummary(TestRunner runner) {
        System.out.println();
        System.out.println("=== Test Summary ===");
        System.out.println("Total tests:  " + runner.totalCount());
        System.out.println("Passed tests: " + runner.passedCount());
        System.out.println("Failed tests: " + runner.failedCount());
        if (runner.failedCount() > 0) {
            System.out.println("Failed test names:");
            for (String failedName : runner.failedTestNames()) {
                System.out.println("  - " + failedName);
            }
            System.out.println("Overall result: FAILURE");
        } else {
            System.out.println("Overall result: SUCCESS");
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class TestRunner {
        private int total;
        private int passed;
        private final List<String> failedNames = new ArrayList<>();

        void run(String testName, ThrowingRunnable testBody) {
            total++;
            try {
                testBody.run();
                passed++;
                System.out.println("[PASS] " + testName);
            } catch (Throwable failure) {
                failedNames.add(testName);
                System.out.println("[FAIL] " + testName + " -> " + failure.getMessage());
                failure.printStackTrace(System.out);
            }
        }

        int totalCount() {
            return total;
        }

        int passedCount() {
            return passed;
        }

        int failedCount() {
            return failedNames.size();
        }

        List<String> failedTestNames() {
            return failedNames;
        }
    }
}
