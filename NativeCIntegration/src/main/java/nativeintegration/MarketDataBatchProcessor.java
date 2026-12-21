package nativeintegration;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

import storage.numeric.MarketDataBatch;

/**
 * Synchronously processes a Module 1 {@link MarketDataBatch} with the Module 3
 * native market-metrics function.
 *
 * <p>The bid and ask input segments are passed directly to {@link NativeMathService};
 * this class does not copy or close Module 1 memory. The caller must keep the source
 * batch alive and must not write to its backing storage while this method is running.
 *
 * <p>Module 1 currently allocates its backing memory from a confined arena. Therefore,
 * this method must be called by that arena's owner thread. Processing is synchronous:
 * the native function does not retain the input pointers after it returns.
 *
 * <p>Each result owns a separate confined arena for its output buffers. The caller must
 * close the returned {@link BatchResult} when the output values are no longer needed.
 */
public final class MarketDataBatchProcessor {

    private final NativeMathService nativeMathService;

    /**
     * Creates a processor using an already configured Module 3 service.
     * This processor does not take ownership of, or close, the service or its library.
     *
     * @param nativeMathService configured native calculation service
     */
    public MarketDataBatchProcessor(NativeMathService nativeMathService) {
        this.nativeMathService = Objects.requireNonNull(
                nativeMathService,
                "nativeMathService must not be null."
        );
    }

    /**
     * Calculates spread and mid-price for every element in a contiguous Module 1 batch.
     *
     * <p>Input bid/ask views are passed directly to Module 3. Two separate native output
     * buffers are allocated and owned by the returned result.
     *
     * @param batch live, contiguous Module 1 batch
     * @return closeable result containing read-only spread and mid-price views
     * @throws NullPointerException if {@code batch} is null
     * @throws IllegalArgumentException if the batch count or output size is invalid
     * @throws IllegalStateException if a source segment is no longer accessible or the
     *                               native calculation fails
     */
    public BatchResult process(MarketDataBatch batch) {
        Objects.requireNonNull(batch, "batch must not be null.");

        long elementCount = batch.elementCount();
        if (elementCount <= 0) {
            throw new IllegalArgumentException(
                    "batch elementCount must be positive, but got: " + elementCount
            );
        }

        final long outputBytes;
        try {
            outputBytes = Math.multiplyExact(
                    elementCount,
                    ValueLayout.JAVA_FLOAT.byteSize()
            );
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(
                    "Batch is too large for native float output buffers: " + elementCount,
                    ex
            );
        }

        // Capture the caller-owned views. NativeMathService validates their liveness,
        // native backing, size, and compatibility before making the downcall.
        MemorySegment bidPrices = batch.bidPrices();
        MemorySegment askPrices = batch.askPrices();

        Arena outputArena = Arena.ofConfined();
        try {
            MemorySegment writableSpreads = outputArena.allocate(
                    outputBytes,
                    ValueLayout.JAVA_FLOAT.byteAlignment()
            );
            MemorySegment writableMidPrices = outputArena.allocate(
                    outputBytes,
                    ValueLayout.JAVA_FLOAT.byteAlignment()
            );

            nativeMathService.calculateMarketMetrics(
                    bidPrices,
                    askPrices,
                    writableSpreads,
                    writableMidPrices,
                    elementCount
            );

            return new BatchResult(
                    outputArena,
                    batch.firstSequence(),
                    elementCount,
                    writableSpreads.asReadOnly(),
                    writableMidPrices.asReadOnly()
            );
        } catch (RuntimeException | Error failure) {
            closeAfterFailure(outputArena, failure);
            throw failure;
        }
    }

    private static void closeAfterFailure(Arena arena, Throwable primaryFailure) {
        try {
            arena.close();
        } catch (RuntimeException | Error closeFailure) {
            primaryFailure.addSuppressed(closeFailure);
        }
    }

    /**
     * Owns the native output buffers produced for one input batch.
     *
     * <p>The output segments are read-only and remain valid until this result is closed.
     * The result's arena is confined, so result access and closing must occur on the
     * thread that called {@link MarketDataBatchProcessor#process(MarketDataBatch)}.
     */
    public static final class BatchResult implements AutoCloseable {

        private final Arena outputArena;
        private final long firstSequence;
        private final long elementCount;
        private final MemorySegment spreads;
        private final MemorySegment midPrices;

        private BatchResult(
                Arena outputArena,
                long firstSequence,
                long elementCount,
                MemorySegment spreads,
                MemorySegment midPrices
        ) {
            this.outputArena = outputArena;
            this.firstSequence = firstSequence;
            this.elementCount = elementCount;
            this.spreads = spreads;
            this.midPrices = midPrices;
        }

        public long firstSequence() {
            return firstSequence;
        }

        public long elementCount() {
            return elementCount;
        }

        /** Returns a read-only native segment, valid until this result is closed. */
        public MemorySegment spreads() {
            ensureOpen();
            return spreads;
        }

        /** Returns a read-only native segment, valid until this result is closed. */
        public MemorySegment midPrices() {
            ensureOpen();
            return midPrices;
        }

        public float spreadAt(long index) {
            checkIndex(index);
            ensureOpen();
            return spreads.getAtIndex(ValueLayout.JAVA_FLOAT, index);
        }

        public float midPriceAt(long index) {
            checkIndex(index);
            ensureOpen();
            return midPrices.getAtIndex(ValueLayout.JAVA_FLOAT, index);
        }

        private void checkIndex(long index) {
            if (index < 0 || index >= elementCount) {
                throw new IndexOutOfBoundsException(
                        "Invalid result index: " + index
                );
            }
        }

        private void ensureOpen() {
            if (!outputArena.scope().isAlive()) {
                throw new IllegalStateException(
                        "BatchResult is closed; its output memory is no longer available."
                );
            }
        }

        /** Closes only this result's output arena; it never closes Module 1 memory. */
        @Override
        public void close() {
            if (outputArena.scope().isAlive()) {
                outputArena.close();
            }
        }
    }
}