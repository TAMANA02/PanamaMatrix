package api.processing;

import processing.vector.ProcessedData;
import storage.numeric.MarketDataBatch;

public interface VectorProcessingService {

    // Fetch raw data from storage and process it.
    ProcessedData processBatch(
            long firstSequence,
            long batchSize
    );

    // Process a batch that another module has already retrieved.
    ProcessedData process(MarketDataBatch batch);
}
