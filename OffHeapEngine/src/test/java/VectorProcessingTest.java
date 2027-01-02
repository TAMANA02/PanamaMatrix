//import memory.OffHeapMemoryAllocation;
//import storage.numeric.OffHeapFloatStorage;
//import storage.numeric.MarketDataBatch;
//import processing.vector.VectorProcessor;
//import processing.vector.ProcessedData;
//
//import java.lang.foreign.Arena;
//import java.lang.foreign.MemorySegment;
//import java.lang.foreign.ValueLayout;
//import java.util.Optional;
//
//public class VectorProcessingTest {
//
//    private static final int SAMPLE_TICKS = 10;
//
//    public static void main(String[] args) {
//
//        try (OffHeapMemoryAllocation allocation =
//                     new OffHeapMemoryAllocation()) {
//
//            // 1. Allocate off-heap memory
//            allocation.allocateMemory();
//
//            OffHeapFloatStorage storage =
//                    new OffHeapFloatStorage(
//                            allocation.getAllocatedSegment()
//                    );
//
//            System.out.println("\n========== OFF-HEAP STORAGE TEST ==========\n");
//
//            // 2. Insert sample market ticks
//            insertSampleTicks(storage);
//
//            // 3. Test individual sequence access
//            testReadBySequence(storage);
//
//            // 4. Test batch retrieval and vector processing
//            testVectorBatchProcessing(storage);
//
//        } catch (Exception e) {
//            System.err.println("Test failed: " + e.getMessage());
//            e.printStackTrace();
//        }
//    }
//
//    private static void insertSampleTicks(OffHeapFloatStorage storage) {
//
//        long timestamp = System.currentTimeMillis();
//
//        float[][] sampleData = {
//                {100.0f, 100.5f},
//                {101.0f, 101.8f},
//                {102.0f, 102.4f},
//                {103.0f, 104.0f},
//                {104.5f, 105.0f},
//                {105.0f, 106.2f},
//                {106.0f, 106.8f},
//                {107.0f, 108.0f},
//                {108.5f, 109.0f},
//                {109.0f, 110.5f}
//        };
//
//        for (int i = 0; i < SAMPLE_TICKS; i++) {
//
//            float bid = sampleData[i][0];
//            float ask = sampleData[i][1];
//
//            storage.insert(
//                    timestamp + i,
//                    bid,
//                    ask,
//                    1000 + i * 10L,
//                    1200 + i * 10L
//            );
//        }
//
//        System.out.println("Inserted ticks: " + SAMPLE_TICKS);
//        System.out.println("Total written: " + storage.getTotalWritten());
//        System.out.println("Stored count: " + storage.getStoredCount());
//    }
//
//    // Test 1: Existing individual sequence access method
//    private static void testReadBySequence(OffHeapFloatStorage storage) {
//
//        System.out.println("\n========== SEQUENCE READ TEST ==========\n");
//
//        for (long sequence = 0; sequence < SAMPLE_TICKS; sequence++) {
//
//            final long currentSequence=sequence;
//
//            storage.readBySequence(sequence).ifPresentOrElse(
//                    tick -> System.out.println(
//                            "Sequence " + currentSequence + " -> " + tick
//                    ),
//                    () -> System.out.println(
//                            "Sequence " + currentSequence + " not available"
//                    )
//            );
//        }
//    }
//
//    // Test 2: Batch retrieval followed by SIMD processing
//    private static void testVectorBatchProcessing(
//            OffHeapFloatStorage storage
//    ) {
//
//        System.out.println("\n========== VECTOR PROCESSING TEST ==========\n");
//
//        long firstSequence = 0;
//        long batchSize = SAMPLE_TICKS;
//
//        // Retrieve existing off-heap data through storage API
//        Optional<MarketDataBatch> optionalBatch =
//                storage.readContiguousBatch(firstSequence, batchSize);
//
//        if (optionalBatch.isEmpty()) {
//            System.out.println("No market data batch available.");
//            return;
//        }
//
//        MarketDataBatch batch = optionalBatch.get();
//
//        int count = Math.toIntExact(batch.elementCount());
//
//        long outputBytes = Math.multiplyExact(
//                (long) count,
//                Float.BYTES
//        );
//
//        // Temporary output memory for vector calculations
//        try (Arena outputArena = Arena.ofConfined()) {
//
//            MemorySegment midPriceOutput =
//                    outputArena.allocate(outputBytes, Float.BYTES);
//
//            MemorySegment spreadOutput =
//                    outputArena.allocate(outputBytes, Float.BYTES);
//
//            VectorProcessor processor = new VectorProcessor();
//
//            // Process actual data retrieved from off-heap storage
//            ProcessedData result = processor.process(
//                    batch,
//                    midPriceOutput,
//                    spreadOutput
//            );
//
//            displayResults(batch, result);
//        }
//    }
//
//    private static void displayResults(
//            MarketDataBatch batch,
//            ProcessedData result
//    ) {
//
//        System.out.println(
//                "Sequence | Bid Price | Ask Price | Mid Price | Spread"
//        );
//
//        System.out.println(
//                "------------------------------------------------------"
//        );
//
//        for (long i = 0; i < result.elementCount(); i++) {
//
//            long sequence = result.firstSequence() + i;
//
//            float bid = batch.bidAt(i);
//            float ask = batch.askAt(i);
//
//            float mid = result.midPriceAt(i);
//            float spread = result.spreadAt(i);
//
//            System.out.printf(
//                    "%8d | %9.2f | %9.2f | %9.2f | %6.2f%n",
//                    sequence,
//                    bid,
//                    ask,
//                    mid,
//                    spread
//            );
//        }
//    }
//}