package validation;

import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;

public final class DummyMarketDataGenerator {

    private static final long BASE_TIMESTAMP =
            1733900000000L;

    private DummyMarketDataGenerator() {
    }

    /**
     * Generates new observations, starting from the storage's
     * next available insertion sequence.
     */
    public static void generate(
            OffHeapFloatStorage storage,
            long count) {

        if (storage == null) {
            throw new IllegalArgumentException(
                    "Storage cannot be null."
            );
        }

        if (count < 0) {
            throw new IllegalArgumentException(
                    "Count cannot be negative."
            );
        }

        long firstSequence = storage.getTotalWritten();

        for (long i = 0; i < count; i++) {

            long sequence = Math.addExact(
                    firstSequence,
                    i
            );

            StoredMarketData data = create(sequence);

            storage.insert(
                    data.timestamp(),
                    data.bid(),
                    data.ask(),
                    data.bidQty(),
                    data.askQty()
            );
        }
    }

    /**
     * Creates a predictable observation for a given sequence.
     */
    public static StoredMarketData create(long sequence) {

        long timestamp = timestampFor(sequence);

        float bid = 2450.00f
                + (sequence % 10_000) * 0.01f;

        float spread = 0.05f
                + (sequence % 5) * 0.01f;

        float ask = bid + spread;

        long bidQty = 100 + (sequence % 4901);

        long askQty = 150 + (sequence % 4801);

        return new StoredMarketData(
                sequence,
                timestamp,
                bid,
                ask,
                bidQty,
                askQty
        );
    }

    public static long timestampFor(long sequence) {

        if (sequence < 0) {
            throw new IllegalArgumentException(
                    "Sequence cannot be negative."
            );
        }

        return Math.addExact(
                BASE_TIMESTAMP,
                Math.multiplyExact(sequence, 1000L)
        );
    }
}