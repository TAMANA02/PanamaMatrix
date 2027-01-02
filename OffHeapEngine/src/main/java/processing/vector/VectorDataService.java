
package processing.vector;

import api.processing.VectorProcessingService;
import storage.numeric.OffHeapFloatStorage;
import storage.numeric.MarketDataBatch;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Optional;
import storage.numeric.ConsumerRegistration;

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

    public Optional<ProcessedData> processNextBatch(
            ConsumerRegistration registration,
            long batchSize
    ) {
        if (registration == null || !registration.isActive()) {
            throw new IllegalArgumentException(
                    "Invalid consumer registration."
            );
        }

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be positive."
            );
        }

        Optional<MarketDataBatch> optionalBatch =
                storage.readNextBatch(registration, batchSize);

        if (optionalBatch.isEmpty()) {
            return Optional.empty();
        }

        MarketDataBatch batch = optionalBatch.get();

        // Process first. Do not acknowledge if processing fails.
        ProcessedData result = process(batch);

        // Exclusive end sequence: first sequence not processed.
        long nextSequence = Math.addExact(
                batch.firstSequence(),
                batch.elementCount()
        );

        storage.acknowledge(registration, nextSequence);

        return Optional.of(result);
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
