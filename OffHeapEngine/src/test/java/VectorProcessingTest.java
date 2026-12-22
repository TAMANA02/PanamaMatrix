import processing.vector.VectorProcessor;
import processing.vector.ProcessedData;
import processing.vector.ProcessedData;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Optional;

import processing.vector.VectorProcessor;
import storage.numeric.MarketDataBatch;
import storage.numeric.OffHeapFloatStorage;

public class VectorProcessingTest {

    public static void main(String[] args) {

        // Existing storage instance assumed to be populated.
        OffHeapFloatStorage storage = getExistingStorage();

        Optional<MarketDataBatch> optionalBatch =
                storage.readContiguousBatch(0, 100);

        if (optionalBatch.isEmpty()) {
            System.out.println("No market data available.");
            return;
        }

        MarketDataBatch batch = optionalBatch.get();

        long outputBytes = Math.multiplyExact(
                batch.elementCount(),
                Float.BYTES
        );

        try (Arena outputArena = Arena.ofShared()) {

            MemorySegment midPriceMemory =
                    outputArena.allocate(outputBytes, 64);

            MemorySegment spreadMemory =
                    outputArena.allocate(outputBytes, 64);

            VectorProcessor processor =
                    new VectorProcessor();

            ProcessedData results = processor.process(
                    batch,
                    midPriceMemory,
                    spreadMemory
            );

            System.out.println(
                    "Vector length: " + processor.getVectorLength()
            );

            System.out.println(
                    "Processed observations: " + results.elementCount()
            );

            for (long i = 0; i < results.elementCount(); i++) {

                float mid = results.midPrices().getAtIndex(
                        java.lang.foreign.ValueLayout.JAVA_FLOAT,
                        i
                );

                float spread = results.spreads().getAtIndex(
                        java.lang.foreign.ValueLayout.JAVA_FLOAT,
                        i
                );

                System.out.printf(
                        "Sequence: %d | Mid: %.4f | Spread: %.4f%n",
                        results.firstSequence() + i,
                        mid,
                        spread
                );
            }
        }
    }

    private static OffHeapFloatStorage getExistingStorage() {
        throw new UnsupportedOperationException(
                "Connect your existing storage instance here."
        );
    }
}