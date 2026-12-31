package storage.numeric;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Registration handle for one independent market-data consumer.
 *
 * The sequence is exclusive: nextSequence() is the first sequence
 * this consumer has not acknowledged yet.
 *
 * A consumer must finish using every MemorySegment view from a batch
 * before acknowledging that batch or deregistering itself.
 */
public final class ConsumerRegistration {

    private final long id;
    private final String name;
    private final AtomicLong nextSequence;
    private volatile boolean active = true;
    private volatile long highestDeliveredSequence;

    ConsumerRegistration(long id, String name, long initialSequence) {
        if (id < 0 || name == null || name.isBlank() || initialSequence < 0) {
            throw new IllegalArgumentException("Invalid consumer registration.");
        }

        this.id = id;
        this.name = name;
        this.nextSequence = new AtomicLong(initialSequence);
        this.highestDeliveredSequence = initialSequence;
    }

    public long id() {
        return id;
    }

    public String name() {
        return name;
    }

    /**
     * Returns the first sequence not yet acknowledged by this consumer.
     */
    public long nextSequence() {
        return nextSequence.get();
    }

    public boolean isActive() {
        return active;
    }

    long getSequenceAcquire() {
        return nextSequence.get();
    }

    void noteBatchDelivered(long exclusiveEndSequence) {
        if (exclusiveEndSequence > highestDeliveredSequence) {
            highestDeliveredSequence = exclusiveEndSequence;
        }
    }

    long highestDeliveredSequence() {
        return highestDeliveredSequence;
    }

    void acknowledge(long nextSequence) {
        this.nextSequence.set(nextSequence);
    }

    void deactivate() {
        active = false;
    }
}
