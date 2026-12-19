package storage.numeric;

import java.util.Optional;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import java.util.Optional;
import Exception.InvalidMarketDataException;
import Exception.MemoryNotAllocatedException;

public class OffHeapFloatStorage {
    /*
     * One logical observation uses:
     *
     * Timestamp    = 8 bytes
     * Bid          = 4 bytes
     * Ask          = 4 bytes
     * Bid quantity = 8 bytes
     * Ask quantity = 8 bytes
     *
     * Total = 32 bytes.
     */

    private static final long BYTES_PER_TICK=32l;
    public static final double HIGH_WATERMARK=0.95d; // after 95 percent memory usage circular array comes in action

    private final MemorySegment backingMemory;

    // Five bounded views of one native allocation.
    private final MemorySegment timestamps;
    private final MemorySegment bids;
    private final MemorySegment asks;
    private final MemorySegment bidQuantities;
    private final MemorySegment askQuantities;

    // Physical capacity of the complete allocation.
    private final long physicalCapacity;

    // Active retention capacity of the circular buffer.
    private final long capacity;


    private final long highWatermarkCount;
    private StorageState storageState = StorageState.APPENDING;

    public enum StorageState {
        APPENDING,
        NEAR_CAPACITY,
        CYCLIC_REUSE
    }



    // Current valid observations.
    private long storedCount = 0;

    // Total observations written since initialization.
    private long totalWritten = 0;


    // ==================================================
    // 1. CONSTRUCTORS
    // ==================================================

    /**
     * Use the complete available MemorySegment capacity.
     */
    public OffHeapFloatStorage(MemorySegment memory) {

        if (memory == null) {
            throw new IllegalArgumentException(
                    "MemorySegment cannot be null."
            );
        }

        if (!memory.scope().isAlive()) {
            throw new MemoryNotAllocatedException(
                    "Memory has already been released."
            );
        }

        this.backingMemory = memory;

        // Derive capacity from the complete allocated memory.
        this.physicalCapacity =
                memory.byteSize() / BYTES_PER_TICK;

        if (physicalCapacity == 0) {
            throw new IllegalArgumentException(
                    "Insufficient memory for one observation."
            );
        }

        // No manually configured retention limit.
        this.capacity = physicalCapacity;

        this.highWatermarkCount = Math.max(
                1L,
                (long) Math.ceil(capacity * HIGH_WATERMARK)
        );

        // Calculate memory region sizes.
        long timestampBytes =
                Math.multiplyExact(capacity, Long.BYTES);

        long floatBytes =
                Math.multiplyExact(capacity, Float.BYTES);

        long quantityBytes = timestampBytes;

        long timestampOffset = 0L;
        long bidOffset = timestampBytes;
        long askOffset = bidOffset + floatBytes;
        long bidQtyOffset = askOffset + floatBytes;
        long askQtyOffset = bidQtyOffset + quantityBytes;

        long requiredBytes = askQtyOffset + quantityBytes;

        if (requiredBytes > memory.byteSize()) {
            throw new IllegalStateException(
                    "Storage regions exceed allocated memory."
            );
        }

        // Create the five bounded memory regions.
        this.timestamps = memory.asSlice(
                timestampOffset,
                timestampBytes
        );

        this.bids = memory.asSlice(
                bidOffset,
                floatBytes
        );

        this.asks = memory.asSlice(
                askOffset,
                floatBytes
        );

        this.bidQuantities = memory.asSlice(
                bidQtyOffset,
                quantityBytes
        );

        this.askQuantities = memory.asSlice(
                askQtyOffset,
                quantityBytes
        );

        System.out.println("\n========== OFF-HEAP STORAGE ==========");
        System.out.println("Allocated bytes: " + memory.byteSize());
        System.out.println("Bytes per observation: " + BYTES_PER_TICK);
        System.out.println("Physical capacity: " + physicalCapacity);
        System.out.println("95% threshold: " + highWatermarkCount);
        System.out.println("Storage mode: " + storageState);
        System.out.println("======================================");
    }


    // ==================================================
    // 2. INSERT MARKET DATA
    // ==================================================

    public void insert(
            long timestamp,
            float bid,
            float ask,
            long bidQty,
            long askQty) {

        ensureMemoryAlive();

        validateMarketData(bid, ask, bidQty, askQty);

        if (totalWritten == Long.MAX_VALUE) {
            throw new IllegalStateException(
                    "Sequence counter exhausted."
            );
        }

        /*
         * APPENDING:
         * Write into unused memory sequentially.
         *
         * NEAR_CAPACITY:
         * Continue using remaining unused memory.
         *
         * CYCLIC_REUSE:
         * Reuse the oldest physical slots.
         */

        long slot;

        if (totalWritten < capacity) {

            // Sequential writing into unused memory.
            slot = totalWritten;

        } else {

            // All slots have been used.
            // Begin circular memory reuse.
            slot = totalWritten % capacity;
        }

        try {

            timestamps.setAtIndex(
                    ValueLayout.JAVA_LONG,
                    slot,
                    timestamp
            );

            bids.setAtIndex(
                    ValueLayout.JAVA_FLOAT,
                    slot,
                    bid
            );

            asks.setAtIndex(
                    ValueLayout.JAVA_FLOAT,
                    slot,
                    ask
            );

            bidQuantities.setAtIndex(
                    ValueLayout.JAVA_LONG,
                    slot,
                    bidQty
            );

            askQuantities.setAtIndex(
                    ValueLayout.JAVA_LONG,
                    slot,
                    askQty
            );

            // Update metadata after writing all five fields.
            totalWritten++;

            if (storedCount < capacity) {
                storedCount++;
            }

            transitionStorageStateIfRequired();

        } catch (RuntimeException e) {

            throw new IllegalStateException(
                    "Failed to insert market data.",
                    e
            );
        }
    }
    private void transitionStorageStateIfRequired() {

        if (storageState == StorageState.APPENDING
                && storedCount >= highWatermarkCount) {

            storageState = StorageState.NEAR_CAPACITY;

            System.out.println(
                    "[WARNING] Off-heap memory has reached 95% capacity."
            );

        }

        if (storedCount >= capacity
                && storageState != StorageState.CYCLIC_REUSE) {

            storageState = StorageState.CYCLIC_REUSE;

            System.out.println(
                    "[INFO] Memory capacity exhausted. Circular reuse enabled."
            );
        }
    }

    private StoredMarketData readPhysicalSequence(long sequence) {

        long slot = sequence % capacity;

        long timestamp = timestamps.getAtIndex(
                ValueLayout.JAVA_LONG,
                slot
        );

        float bid = bids.getAtIndex(
                ValueLayout.JAVA_FLOAT,
                slot
        );

        float ask = asks.getAtIndex(
                ValueLayout.JAVA_FLOAT,
                slot
        );

        long bidQty = bidQuantities.getAtIndex(
                ValueLayout.JAVA_LONG,
                slot
        );

        long askQty = askQuantities.getAtIndex(
                ValueLayout.JAVA_LONG,
                slot
        );

        return new StoredMarketData(
                sequence,
                timestamp,
                bid,
                ask,
                bidQty,
                askQty
        );
    }


    // ==================================================
    // 3. READ BY CHRONOLOGICAL INDEX
    // ==================================================

    /**
     * Logical index zero represents the oldest retained
     * observation, not physical memory slot zero.
     */
    public StoredMarketData read(long logicalIndex) {

        ensureMemoryAlive();

        if (logicalIndex < 0 || logicalIndex >= storedCount) {
            throw new IndexOutOfBoundsException(
                    "Invalid logical index: " + logicalIndex
            );
        }

        long sequence = Math.addExact(
                getOldestSequence(),
                logicalIndex
        );

        return readPhysicalSequence(sequence);
    }

    public Optional<StoredMarketData> readBySequence(
            long sequence) {

        ensureMemoryAlive();

        if (sequence < 0) {
            throw new IllegalArgumentException(
                    "Sequence cannot be negative."
            );
        }

        long oldestSequence = getOldestSequence();

        if (sequence < oldestSequence) {
            throw new IndexOutOfBoundsException(
                    "Requested sequence has been overwritten. "
                            + "Oldest available sequence: " + oldestSequence
            );
        }

        if (sequence >= totalWritten) {
            return Optional.empty();
        }

        return Optional.of(
                readPhysicalSequence(sequence)
        );
    }

    public Optional<MarketDataBatch> readContiguousBatch(
            long firstSequence,
            long maximumElements) {

        ensureMemoryAlive();

        if (firstSequence < 0) {
            throw new IllegalArgumentException(
                    "Sequence cannot be negative."
            );
        }

        if (maximumElements <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be positive."
            );
        }

        long oldestSequence = getOldestSequence();

        if (firstSequence < oldestSequence) {
            throw new IndexOutOfBoundsException(
                    "Requested batch contains overwritten data."
            );
        }

        if (firstSequence >= totalWritten) {
            return Optional.empty();
        }

        long startSlot = firstSequence % capacity;

        long elementsBeforeWrap = capacity - startSlot;

        long availableElements = totalWritten - firstSequence;

        long batchCount = Math.min(
                maximumElements,
                Math.min(elementsBeforeWrap, availableElements)
        );

        long timestampOffset =
                Math.multiplyExact(startSlot, Long.BYTES);

        long floatOffset =
                Math.multiplyExact(startSlot, Float.BYTES);

        long timestampBytes =
                Math.multiplyExact(batchCount, Long.BYTES);

        long floatBytes =
                Math.multiplyExact(batchCount, Float.BYTES);

        MarketDataBatch batch = new MarketDataBatch(

                firstSequence,
                batchCount,

                timestamps.asSlice(
                        timestampOffset,
                        timestampBytes
                ).asReadOnly(),

                bids.asSlice(
                        floatOffset,
                        floatBytes
                ).asReadOnly(),

                asks.asSlice(
                        floatOffset,
                        floatBytes
                ).asReadOnly(),

                bidQuantities.asSlice(
                        timestampOffset,
                        timestampBytes
                ).asReadOnly(),

                askQuantities.asSlice(
                        timestampOffset,
                        timestampBytes
                ).asReadOnly()
        );

        return Optional.of(batch);
    }
    // ==================================================
    // 4. FIND DATA BY TIMESTAMP
    // ==================================================

    /**
     * Searches the currently retained observations.
     *
     * Returns the oldest retained match if timestamps
     * are duplicated.
     */
    public Optional<StoredMarketData> findByTimestamp(
            long requestedTimestamp) {

        ensureMemoryAlive();

        long oldestSequence = totalWritten - storedCount;

        for (long logicalIndex = 0;
             logicalIndex < storedCount;
             logicalIndex++) {

            long sequence = Math.addExact(
                    oldestSequence,
                    logicalIndex
            );

            long slot = sequence % capacity;

            long storedTimestamp = timestamps.getAtIndex(
                    ValueLayout.JAVA_LONG,
                    slot
            );

            if (storedTimestamp == requestedTimestamp) {

                return Optional.of(read(logicalIndex));
            }
        }

        // Timestamp was not found in retained memory.
        return Optional.empty();
    }


    // ==================================================
    // 5. VALIDATE MARKET DATA
    // ==================================================

    private void validateMarketData(
            float bid,
            float ask,
            long bidQty,
            long askQty) {

        if (!Float.isFinite(bid) ||
                !Float.isFinite(ask)) {

            throw new InvalidMarketDataException(
                    "Bid and ask must be finite float values."
            );
        }

        if (bid <= 0 || ask <= 0 || ask < bid) {

            throw new InvalidMarketDataException(
                    "Invalid bid/ask prices."
            );
        }

        if (bidQty < 0 || askQty < 0) {

            throw new InvalidMarketDataException(
                    "Market quantities cannot be negative."
            );
        }
    }


    // ==================================================
    // 6. MEMORY LIFECYCLE VALIDATION
    // ==================================================

    private void ensureMemoryAlive() {

        if (!backingMemory.scope().isAlive()) {

            throw new MemoryNotAllocatedException(
                    "Native memory has been released."
            );
        }
    }


    // ==================================================
    // 7. CAPACITY AND STORAGE INFORMATION
    // ==================================================

    public long getCapacity() {
        ensureMemoryAlive();
        return capacity;
    }

    public long getPhysicalCapacity() {
        ensureMemoryAlive();
        return physicalCapacity;
    }

    public long getStoredCount() {
        return storedCount;
    }

    public long getTotalWritten() {
        return totalWritten;
    }

    public long getOldestSequence() {
        return totalWritten - storedCount;
    }

    public long getNewestSequence() {
        return storedCount == 0
                ? -1
                : totalWritten - 1;
    }

    public long getAllocatedBytes() {
        ensureMemoryAlive();
        return backingMemory.byteSize();
    }

    public long getActiveStorageBytes() {
        return Math.multiplyExact(
                capacity,
                BYTES_PER_TICK
        );
    }


    public long getRetainedDataBytes() {
        return Math.multiplyExact(
                storedCount,
                BYTES_PER_TICK
        );
    }


    // ==================================================
    // 8. READ-ONLY PRICE REGIONS FOR FUTURE PROCESSING
    // ==================================================

    /**
     * Provides a read-only view of the bid float array.
     * Intended for future Vector API processing.
     */
    public MemorySegment getBidPricesView() {

        ensureMemoryAlive();
        return bids.asReadOnly();
    }

    /**
     * Provides a read-only view of the ask float array.
     */
    public MemorySegment getAskPricesView() {

        ensureMemoryAlive();
        return asks.asReadOnly();
    }
    public StorageState getStorageState() {
        ensureMemoryAlive();
        return storageState;
    }

    public long getRemainingCapacity() {
        ensureMemoryAlive();
        return capacity - storedCount;
    }

    public double getMemoryUtilization() {
        ensureMemoryAlive();

        return (double) storedCount / capacity * 100.0;
    }

}
