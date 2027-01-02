
package processing.vector;

import api.processing.VectorProcessingService;
import storage.numeric.OffHeapFloatStorage;
import storage.numeric.MarketDataBatch;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Optional;

public class VectorDataService implements VectorProcessingService {

    private final OffHeapFloatStorage storage;
    private final VectorProcessor processor;
    private final Arena outputArena;

    public VectorDataService(
            OffHeapFloatStorage storage,
            Arena outputArena
    ) {

        if (storage == null || outputArena == null) {
            throw new IllegalArgumentException(
                    "Storage and output arena cannot be null."
            );
        }

        this.storage = storage;
        this.outputArena = outputArena;
        this.processor = new VectorProcessor();
    }
    @Override
    public ProcessedData process(MarketDataBatch batch) {

        if (batch == null) {
            throw new IllegalArgumentException(
                    "Batch cannot be null."
            );
        }

        long outputBytes = Math.multiplyExact(
                batch.elementCount(),
                Float.BYTES
        );

        MemorySegment midPriceOutput =
                outputArena.allocate(outputBytes, Float.BYTES);

        MemorySegment spreadOutput =
                outputArena.allocate(outputBytes, Float.BYTES);

        return processor.process(
                batch,
                midPriceOutput,
                spreadOutput
        );
    }

    // Retrieve raw data and calculate mid-prices and spreads
    @Override
    public ProcessedData processBatch(
            long firstSequence,
            long batchSize
    ) {
        if (firstSequence < 0 || batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Invalid sequence or batch size."
            );
        }

        MarketDataBatch batch = storage.readContiguousBatch(
                firstSequence,
                batchSize
        ).orElseThrow(() -> new IllegalArgumentException(
                "No market data available for requested sequence."
        ));

        return process(batch);
    }

    // Access the underlying processor if additional processing
    // operations are needed internally.
    public VectorProcessor getProcessor() {
        return processor;
    }
}
