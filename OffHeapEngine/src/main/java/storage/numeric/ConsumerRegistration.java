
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

        if (id < 0 || name == null || name.isBlank()
                || initialSequence < 0) {
            throw new IllegalArgumentException(
                    "Invalid consumer registration."
            );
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
     * Returns the first sequence not yet acknowledged.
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

    /**
     * Records the exclusive end sequence of a delivered batch.
     */
    synchronized void noteBatchDelivered(long exclusiveEndSequence) {

        if (!active) {
            throw new IllegalStateException(
                    "Consumer registration is inactive."
            );
        }

        if (exclusiveEndSequence > highestDeliveredSequence) {
            highestDeliveredSequence = exclusiveEndSequence;
        }
    }

    long highestDeliveredSequence() {
        return highestDeliveredSequence;
    }

    /**
     * Advances the consumer cursor after successful processing.
     */
    synchronized void acknowledge(long nextSequence) {

        if (!active) {
            throw new IllegalStateException(
                    "Consumer registration is inactive."
            );
        }

        long currentSequence = this.nextSequence.get();

        if (nextSequence < currentSequence) {
            throw new IllegalArgumentException(
                    "Acknowledgement cannot move backwards."
            );
        }

        if (nextSequence > highestDeliveredSequence) {
            throw new IllegalArgumentException(
                    "Cannot acknowledge data that was not delivered."
            );
        }

        this.nextSequence.set(nextSequence);
    }

    void deactivate() {
        active = false;
    }
}
