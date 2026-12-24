
package processing.vector;

import storage.numeric.OffHeapFloatStorage;
import storage.numeric.MarketDataBatch;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Optional;

public class VectorDataService {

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

    // Retrieve raw data and calculate mid-prices and spreads
    public ProcessedData processBatch(
            long firstSequence,
            long batchSize
    ) {

        if (firstSequence < 0 || batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Invalid sequence or batch size."
            );
        }

        Optional<MarketDataBatch> optionalBatch =
                storage.readContiguousBatch(
                        firstSequence,
                        batchSize
                );

        MarketDataBatch batch = optionalBatch.orElseThrow(
                () -> new IllegalArgumentException(
                        "No market data available for requested sequence."
                )
        );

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

    // Access the underlying processor if additional processing
    // operations are needed internally.
    public VectorProcessor getProcessor() {
        return processor;
    }
}
