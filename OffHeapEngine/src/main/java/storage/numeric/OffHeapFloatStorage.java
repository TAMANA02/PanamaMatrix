package storage.numeric;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import Exception.InvalidMarketDataException;
import Exception.MemoryNotAllocatedException;
import api.marketdata.MarketDataReader;

/**
 * Structure-of-Arrays off-heap market-data storage.
 *
 * Producer model:
 * - insert() calls are serialized by producerLock.
 * - Each inserted observation is published only after all five fields
 *   have been written.
 *
 * Consumer model:
 * - Legacy single-consumer methods remain available.
 * - Registered consumers maintain independent sequence cursors.
 * - When registered consumers exist, the slowest registered consumer
 *   determines the oldest sequence that must be retained.
 * - A consumer acknowledges only after it has finished using its batch.
 *
 * Important: read-only MemorySegment views are not snapshots. The consumer
 * must not retain or use a batch after acknowledging it.
 */
public class OffHeapFloatStorage implements MarketDataReader {

    private static final long BYTES_PER_TICK = 32L;
    public static final double HIGH_WATERMARK = 0.95d;

    private static final VarHandle PUBLISHED_SEQUENCE;
    private static final VarHandle LEGACY_CONSUMED_SEQUENCE;

    static {
        try {
            PUBLISHED_SEQUENCE = MethodHandles.lookup().findVarHandle(
                    OffHeapFloatStorage.class,
                    "publishedSequence",
                    long.class
            );

            LEGACY_CONSUMED_SEQUENCE = MethodHandles.lookup().findVarHandle(
                    OffHeapFloatStorage.class,
                    "legacyConsumedSequence",
                    long.class
            );
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final MemorySegment backingMemory;
    private final MemorySegment timestamps;
    private final MemorySegment bids;
    private final MemorySegment asks;
    private final MemorySegment bidQuantities;
    private final MemorySegment askQuantities;

    private final long physicalCapacity;
    private final long capacity;
    private final long highWatermarkCount;

    private final Object producerLock = new Object();
    private final Object consumerRegistryLock = new Object();

    private final Map<Long, ConsumerRegistration> consumers =
            new ConcurrentHashMap<>();
    private final AtomicLong nextConsumerId = new AtomicLong(1L);

    private volatile long publishedSequence = 0L;
    private volatile long legacyConsumedSequence = 0L;

    private volatile boolean legacyConsumerEnabled = false;
    private volatile StorageState storageState = StorageState.APPENDING;

    // Single-producer-owned counters, protected by producerLock.
    private long totalWritten = 0L;
    private long storedCount = 0L;

    public enum StorageState {
        APPENDING,
        NEAR_CAPACITY,
        CYCLIC_REUSE
    }

    public OffHeapFloatStorage(MemorySegment memory) {
        if (memory == null) {
            throw new IllegalArgumentException("MemorySegment cannot be null.");
        }
        if (!memory.scope().isAlive()) {
            throw new MemoryNotAllocatedException("Memory has already been released.");
        }

        this.backingMemory = memory;
        this.physicalCapacity = memory.byteSize() / BYTES_PER_TICK;

        if (physicalCapacity == 0) {
            throw new IllegalArgumentException(
                    "Insufficient memory for one observation."
            );
        }

        this.capacity = physicalCapacity;
        this.highWatermarkCount = Math.max(
                1L,
                (long) Math.ceil(capacity * HIGH_WATERMARK)
        );

        long timestampBytes = Math.multiplyExact(capacity, Long.BYTES);
        long floatBytes = Math.multiplyExact(capacity, Float.BYTES);
        long quantityBytes = timestampBytes;

        long bidOffset = timestampBytes;
        long askOffset = bidOffset + floatBytes;
        long bidQuantityOffset = askOffset + floatBytes;
        long askQuantityOffset = bidQuantityOffset + quantityBytes;
        long requiredBytes = askQuantityOffset + quantityBytes;

        if (requiredBytes > memory.byteSize()) {
            throw new IllegalStateException(
                    "Storage regions exceed allocated memory."
            );
        }

        this.timestamps = memory.asSlice(0L, timestampBytes);
        this.bids = memory.asSlice(bidOffset, floatBytes);
        this.asks = memory.asSlice(askOffset, floatBytes);
        this.bidQuantities = memory.asSlice(
                bidQuantityOffset, quantityBytes
        );
        this.askQuantities = memory.asSlice(
                askQuantityOffset, quantityBytes
        );

        System.out.println("\\n========== OFF-HEAP STORAGE ==========");
        System.out.println("Allocated bytes: " + memory.byteSize());
        System.out.println("Bytes per observation: " + BYTES_PER_TICK);
        System.out.println("Physical capacity: " + physicalCapacity);
        System.out.println("95% threshold: " + highWatermarkCount);
        System.out.println("Storage mode: " + storageState);
        System.out.println("======================================");
    }

    // ---------------------------------------------------------------------
    // Producer
    // ---------------------------------------------------------------------

    /**
     * Inserts one observation. Multiple callers are serialized, although
     * a single producer thread is still recommended for the market-data path.
     */
    public void insert(
            long timestamp,
            float bid,
            float ask,
            long bidQty,
            long askQty
    ) {
        ensureMemoryAlive();
        validateMarketData(bid, ask, bidQty, askQty);

        synchronized (producerLock) {
            if (totalWritten == Long.MAX_VALUE) {
                throw new IllegalStateException("Sequence counter exhausted.");
            }

            long sequence = totalWritten;
            long minimumRequiredSequence = getMinimumRequiredSequence();

            /*
             * A slot can be reused only when every registered consumer has
             * acknowledged the sequence that previously occupied that slot.
             */
            if (hasActiveRegisteredConsumers()
                    && sequence - minimumRequiredSequence >= capacity) {
                throw new IllegalStateException(
                        "Off-heap buffer is full. The slowest registered "
                                + "consumer must acknowledge more observations."
                );
            }

            /*
             * Preserve the old single-consumer API. It becomes an active
             * retention gate only after advanceConsumedSequence() is used.
             */
            if (!hasActiveRegisteredConsumers() && legacyConsumerEnabled
                    && sequence - getLegacyConsumedSequence() >= capacity) {
                throw new IllegalStateException(
                        "Off-heap buffer is full. The legacy consumer "
                                + "must acknowledge more observations."
                );
            }

            long slot = sequence % capacity;

            try {
                timestamps.setAtIndex(ValueLayout.JAVA_LONG, slot, timestamp);
                bids.setAtIndex(ValueLayout.JAVA_FLOAT, slot, bid);
                asks.setAtIndex(ValueLayout.JAVA_FLOAT, slot, ask);
                bidQuantities.setAtIndex(ValueLayout.JAVA_LONG, slot, bidQty);
                askQuantities.setAtIndex(ValueLayout.JAVA_LONG, slot, askQty);

                totalWritten++;
                storedCount = Math.min(capacity, storedCount + 1L);

                transitionStorageStateIfRequired();

                // Release publication occurs after every field is written.
                PUBLISHED_SEQUENCE.setRelease(this, totalWritten);
            } catch (RuntimeException e) {
                throw new IllegalStateException(
                        "Failed to insert market data.", e
                );
            }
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

    // ---------------------------------------------------------------------
    // Consumer registration lifecycle
    // ---------------------------------------------------------------------

    /**
     * Registers a consumer starting at the oldest sequence currently retained.
     * This allows a newly registered consumer to process the existing backlog.
     */
    public ConsumerRegistration registerConsumer(String name) {
        ensureMemoryAlive();

        synchronized (producerLock) {
            synchronized (consumerRegistryLock) {
                if (name == null || name.isBlank()) {
                    throw new IllegalArgumentException(
                            "Consumer name cannot be blank."
                    );
                }

                long initialSequence = Math.max(
                        0L,
                        getPublishedSequence() - capacity
                );

                long id = nextConsumerId.getAndIncrement();
                ConsumerRegistration registration =
                        new ConsumerRegistration(id, name, initialSequence);

                consumers.put(id, registration);
                return registration;
            }
        }
    }

    /**
     * Deregister only after the consumer has stopped and no longer uses any
     * previously returned batch views.
     */
    public void deregisterConsumer(ConsumerRegistration registration) {
        ensureMemoryAlive();
        validateRegistrationReference(registration);

        synchronized (producerLock) {
            synchronized (consumerRegistryLock) {
                ConsumerRegistration existing =
                        consumers.get(registration.id());

                if (existing != registration || !registration.isActive()) {
                    throw new IllegalStateException(
                            "Consumer is not registered or is already inactive."
                    );
                }

                consumers.remove(registration.id());
                registration.deactivate();
            }
        }
    }

    public int getRegisteredConsumerCount() {
        ensureMemoryAlive();
        return consumers.size();
    }

    /**
     * Returns the slowest active registered consumer's next sequence.
     * If no registered consumers exist, returns the legacy cursor.
     */
    public long getMinimumConsumerSequence() {
        ensureMemoryAlive();

        if (consumers.isEmpty()) {
            return getLegacyConsumedSequence();
        }

        long minimum = Long.MAX_VALUE;
        for (ConsumerRegistration registration : consumers.values()) {
            if (registration.isActive()) {
                minimum = Math.min(
                        minimum,
                        registration.getSequenceAcquire()
                );
            }
        }

        return minimum == Long.MAX_VALUE
                ? getLegacyConsumedSequence()
                : minimum;
    }

    private boolean hasActiveRegisteredConsumers() {
        return !consumers.isEmpty();
    }

    private long getMinimumRequiredSequence() {
        if (hasActiveRegisteredConsumers()) {
            long minimum = Long.MAX_VALUE;
            for (ConsumerRegistration registration : consumers.values()) {
                if (registration.isActive()) {
                    minimum = Math.min(
                            minimum,
                            registration.getSequenceAcquire()
                    );
                }
            }
            return minimum == Long.MAX_VALUE
                    ? getPublishedSequence()
                    : minimum;
        }

        return legacyConsumerEnabled
                ? getLegacyConsumedSequence()
                : Math.max(0L, getPublishedSequence() - capacity);
    }

    private void validateRegistrationReference(
            ConsumerRegistration registration
    ) {
        if (registration == null) {
            throw new IllegalArgumentException(
                    "Consumer registration cannot be null."
            );
        }
    }

    private void validateActiveRegistration(
            ConsumerRegistration registration
    ) {
        validateRegistrationReference(registration);

        ConsumerRegistration existing = consumers.get(registration.id());
        if (existing != registration || !registration.isActive()) {
            throw new IllegalStateException(
                    "Consumer registration is not active in this storage."
            );
        }
    }

    // ---------------------------------------------------------------------
    // Consumer-specific retrieval and acknowledgement
    // ---------------------------------------------------------------------

    /**
     * Retrieves the next contiguous batch for this consumer.
     * Repeated calls return the same batch until it is acknowledged.
     */
    public Optional<MarketDataBatch> readNextBatch(
            ConsumerRegistration registration,
            long maximumElements
    ) {
        ensureMemoryAlive();
        validateActiveRegistration(registration);

        if (maximumElements <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be positive."
            );
        }

        long firstSequence = registration.getSequenceAcquire();
        long published = getPublishedSequence();

        if (firstSequence >= published) {
            return Optional.empty();
        }

        Optional<MarketDataBatch> batch = createContiguousBatch(
                firstSequence,
                maximumElements,
                published
        );

        if (batch.isEmpty()) {
            return Optional.empty();
        }

        MarketDataBatch value = batch.get();

        long nextSequence = Math.addExact(
                value.firstSequence(),
                value.elementCount()
        );

        registration.noteBatchDelivered(nextSequence);

        return Optional.of(value);
    }

    /**
     * Acknowledge an exclusive next sequence. For example, acknowledging 25
     * means this consumer has completely finished with sequences 0 through 24
     * (or, more generally, everything before sequence 25).
     */
    public void acknowledge(
            ConsumerRegistration registration,
            long nextSequence
    ) {
        ensureMemoryAlive();
        validateActiveRegistration(registration);

        long current = registration.getSequenceAcquire();
        long published = getPublishedSequence();

        if (nextSequence < current) {
            throw new IllegalArgumentException(
                    "Consumer sequence cannot move backwards."
            );
        }
        if (nextSequence > published) {
            throw new IllegalArgumentException(
                    "Cannot acknowledge unpublished observations."
            );
        }
        if (nextSequence > registration.highestDeliveredSequence()) {
            throw new IllegalArgumentException(
                    "Cannot acknowledge observations that were not delivered "
                            + "to this consumer."
            );
        }

        registration.acknowledge(nextSequence);
    }

    // ---------------------------------------------------------------------
    // Legacy single-consumer access (kept for existing callers)
    // ---------------------------------------------------------------------

    public StoredMarketData read(long logicalIndex) {
        ensureMemoryAlive();

        long published = getPublishedSequence();
        long oldestSequence = Math.max(
                getOldestSequence(),
                getLegacyConsumedSequence()
        );
        long readableCount = published - oldestSequence;

        if (logicalIndex < 0 || logicalIndex >= readableCount) {
            throw new IndexOutOfBoundsException(
                    "Invalid or already-consumed logical index: " + logicalIndex
            );
        }

        return readPhysicalSequence(
                Math.addExact(oldestSequence, logicalIndex)
        );
    }

    @Override
    public Optional<StoredMarketData> readBySequence(long sequence) {
        ensureMemoryAlive();

        if (sequence < 0) {
            throw new IllegalArgumentException(
                    "Sequence cannot be negative."
            );
        }

        long published = getPublishedSequence();
        long consumed = getLegacyConsumedSequence();

        if (sequence >= published) {
            return Optional.empty();
        }

        validateLegacyReadableSequence(sequence, published, consumed);
        return Optional.of(readPhysicalSequence(sequence));
    }

    @Override
    public Optional<MarketDataBatch> readContiguousBatch(
            long firstSequence,
            long maximumElements
    ) {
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

        long published = getPublishedSequence();
        if (firstSequence >= published) {
            return Optional.empty();
        }

        validateLegacyReadableSequence(
                firstSequence,
                published,
                getLegacyConsumedSequence()
        );

        return createContiguousBatch(
                firstSequence,
                maximumElements,
                published
        );
    }

    public long getConsumedSequence() {
        ensureMemoryAlive();
        return getLegacyConsumedSequence();
    }

    /**
     * Legacy acknowledgement. Use acknowledge(registration, nextSequence)
     * when working with registered consumers.
     */
    public void advanceConsumedSequence(long nextSequence) {
        ensureMemoryAlive();
        legacyConsumerEnabled = true;

        while (true) {
            long current = getLegacyConsumedSequence();
            long published = getPublishedSequence();

            if (nextSequence < current) {
                throw new IllegalArgumentException(
                        "Consumer sequence cannot move backwards."
                );
            }
            if (nextSequence > published) {
                throw new IllegalArgumentException(
                        "Cannot consume unpublished observations."
                );
            }
            if (nextSequence == current) {
                return;
            }

            if (LEGACY_CONSUMED_SEQUENCE.compareAndSet(
                    this, current, nextSequence
            )) {
                return;
            }
        }
    }

    private long getLegacyConsumedSequence() {
        return (long) LEGACY_CONSUMED_SEQUENCE.getAcquire(this);
    }

    private void validateLegacyReadableSequence(
            long sequence,
            long published,
            long consumed
    ) {
        if (sequence < consumed) {
            throw new IllegalStateException(
                    "Sequence has already been acknowledged by the legacy consumer: "
                            + sequence
            );
        }
        if (sequence < getOldestSequence()) {
            throw new IllegalStateException(
                    "Sequence is no longer retained: " + sequence
            );
        }
        if (sequence >= published) {
            throw new IllegalArgumentException(
                    "Sequence has not been published: " + sequence
            );
        }
    }

    // ---------------------------------------------------------------------
    // Shared batch construction and physical reads
    // ---------------------------------------------------------------------

    private Optional<MarketDataBatch> createContiguousBatch(
            long firstSequence,
            long maximumElements,
            long published
    ) {
        long oldestRetained = getOldestSequence();

        if (firstSequence < oldestRetained) {
            throw new IllegalStateException(
                    "Requested sequence has been overwritten: " + firstSequence
            );
        }

        long startSlot = firstSequence % capacity;
        long elementsBeforeWrap = capacity - startSlot;
        long availableElements = published - firstSequence;

        long batchCount = Math.min(
                maximumElements,
                Math.min(elementsBeforeWrap, availableElements)
        );

        if (batchCount <= 0) {
            return Optional.empty();
        }

        long timestampOffset = Math.multiplyExact(
                startSlot, Long.BYTES
        );
        long floatOffset = Math.multiplyExact(
                startSlot, Float.BYTES
        );
        long timestampBytes = Math.multiplyExact(
                batchCount, Long.BYTES
        );
        long floatBytes = Math.multiplyExact(
                batchCount, Float.BYTES
        );

        MarketDataBatch batch = new MarketDataBatch(
                firstSequence,
                batchCount,
                timestamps.asSlice(timestampOffset, timestampBytes).asReadOnly(),
                bids.asSlice(floatOffset, floatBytes).asReadOnly(),
                asks.asSlice(floatOffset, floatBytes).asReadOnly(),
                bidQuantities.asSlice(timestampOffset, timestampBytes).asReadOnly(),
                askQuantities.asSlice(timestampOffset, timestampBytes).asReadOnly()
        );

        return Optional.of(batch);
    }

    private StoredMarketData readPhysicalSequence(long sequence) {
        long slot = sequence % capacity;

        long timestamp = timestamps.getAtIndex(
                ValueLayout.JAVA_LONG, slot
        );
        float bid = bids.getAtIndex(ValueLayout.JAVA_FLOAT, slot);
        float ask = asks.getAtIndex(ValueLayout.JAVA_FLOAT, slot);
        long bidQty = bidQuantities.getAtIndex(
                ValueLayout.JAVA_LONG, slot
        );
        long askQty = askQuantities.getAtIndex(
                ValueLayout.JAVA_LONG, slot
        );

        return new StoredMarketData(
                sequence, timestamp, bid, ask, bidQty, askQty
        );
    }

    // ---------------------------------------------------------------------
    // Timestamp search and validation
    // ---------------------------------------------------------------------

    @Override
    public Optional<StoredMarketData> findByTimestamp(long requestedTimestamp) {
        ensureMemoryAlive();

        long published = getPublishedSequence();
        long oldestSequence = Math.max(
                getOldestSequence(),
                getLegacyConsumedSequence()
        );

        for (long sequence = oldestSequence;
             sequence < published;
             sequence++) {

            long slot = sequence % capacity;
            long storedTimestamp = timestamps.getAtIndex(
                    ValueLayout.JAVA_LONG, slot
            );

            if (storedTimestamp == requestedTimestamp) {
                return Optional.of(readPhysicalSequence(sequence));
            }
        }

        return Optional.empty();
    }

    private void validateMarketData(
            float bid,
            float ask,
            long bidQty,
            long askQty
    ) {
        if (!Float.isFinite(bid) || !Float.isFinite(ask)) {
            throw new InvalidMarketDataException(
                    "Bid and ask must be finite float values."
            );
        }
        if (bid <= 0 || ask <= 0 || ask < bid) {
            throw new InvalidMarketDataException("Invalid bid/ask prices.");
        }
        if (bidQty < 0 || askQty < 0) {
            throw new InvalidMarketDataException(
                    "Market quantities cannot be negative."
            );
        }
    }

    private void ensureMemoryAlive() {
        if (!backingMemory.scope().isAlive()) {
            throw new MemoryNotAllocatedException(
                    "Native memory has been released."
            );
        }
    }

    // ---------------------------------------------------------------------
    // Metadata
    // ---------------------------------------------------------------------

    @Override
    public long getCapacity() {
        ensureMemoryAlive();
        return capacity;
    }

    public long getPhysicalCapacity() {
        ensureMemoryAlive();
        return physicalCapacity;
    }

    @Override
    public long getStoredCount() {
        return Math.min(getPublishedSequence(), capacity);
    }

    @Override
    public long getTotalWritten() {
        return getPublishedSequence();
    }

    @Override
    public long getOldestSequence() {
        return Math.max(0L, getPublishedSequence() - capacity);
    }

    @Override
    public long getNewestSequence() {
        long published = getPublishedSequence();
        return published == 0L ? -1L : published - 1L;
    }

    public long getAllocatedBytes() {
        ensureMemoryAlive();
        return backingMemory.byteSize();
    }

    public long getActiveStorageBytes() {
        return Math.multiplyExact(capacity, BYTES_PER_TICK);
    }

    /**
     * Returns free slots relative to the slowest active consumer.
     * If there are no registered consumers and no legacy consumer has
     * acknowledged data, the circular buffer can overwrite old retained data.
     */
    public long getRemainingCapacity() {
        long published = getPublishedSequence();

        if (hasActiveRegisteredConsumers()) {
            return Math.max(
                    0L,
                    capacity - (published - getMinimumConsumerSequence())
            );
        }

        if (legacyConsumerEnabled) {
            return Math.max(
                    0L,
                    capacity - (published - getLegacyConsumedSequence())
            );
        }

        return capacity;
    }

    public double getMemoryUtilization() {
        return (double) getStoredCount() / capacity * 100.0;
    }

    public StorageState getStorageState() {
        ensureMemoryAlive();
        return storageState;
    }

    public long getRetainedDataBytes() {
        return Math.multiplyExact(getStoredCount(), BYTES_PER_TICK);
    }

    public MemorySegment getBidPricesView() {
        ensureMemoryAlive();
        return bids.asReadOnly();
    }

    public MemorySegment getAskPricesView() {
        ensureMemoryAlive();
        return asks.asReadOnly();
    }

    public long getPublishedSequence() {
        ensureMemoryAlive();
        return (long) PUBLISHED_SEQUENCE.getAcquire(this);
    }

    /**
     * Legacy single-consumer cursor. Registered consumers have their own
     * sequence values and should use ConsumerRegistration.nextSequence().
     */
    public long getConsumedSequenceLegacy() {
        return getConsumedSequence();
    }

    public List<String> getConsumerStatus() {
        ensureMemoryAlive();

        List<String> status = new ArrayList<>();
        for (ConsumerRegistration registration : consumers.values()) {
            if (registration.isActive()) {
                status.add(
                        registration.name()
                                + " (id=" + registration.id()
                                + ", nextSequence="
                                + registration.nextSequence() + ")"
                );
            }
        }
        status.sort(String::compareTo);
        return List.copyOf(status);
    }
}
