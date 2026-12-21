
package marketdata;

import storage.numeric.StoredMarketData;

public final class ReferenceTickFactory {

    private static final long BASE_TIMESTAMP = 1733900000000L;

    private ReferenceTickFactory() {}

    public static StoredMarketData create(long sequence) {
        float bid = 2450.00f + (sequence % 10_000) * 0.01f;
        float spread = 0.05f + (sequence % 5) * 0.01f;

        return new StoredMarketData(
                sequence,
                BASE_TIMESTAMP + sequence * 1000L,
                bid,
                bid + spread,
                100 + (sequence % 4901),
                150 + (sequence % 4801)
        );
    }
}
