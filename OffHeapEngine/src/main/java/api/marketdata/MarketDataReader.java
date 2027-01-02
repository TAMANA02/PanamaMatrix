package api.marketdata;
import storage.numeric.MarketDataBatch;
import storage.numeric.StoredMarketData;

import java.util.Optional;
public interface MarketDataReader {

        // Read one observation using its logical index.
        StoredMarketData read(long logicalIndex);

        // Read one observation using its absolute sequence number.
        Optional<StoredMarketData> readBySequence(long sequence);

        // Search retained observations by timestamp.
        Optional<StoredMarketData> findByTimestamp(long timestamp);

        // Obtain a contiguous, read-only batch of market data.
        Optional<MarketDataBatch> readContiguousBatch(
                long firstSequence,
                long requestedCount
        );

        // Storage metadata.
        long getTotalWritten();

        long getStoredCount();

        long getCapacity();

        long getOldestSequence();

        long getNewestSequence();
    }

