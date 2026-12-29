package marketdata;

import memory.OffHeapMemoryAllocation;
import org.junit.jupiter.api.Test;
import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;

import static org.junit.jupiter.api.Assertions.*;

class RealAllocatorIntegrationTest {

    @Test
    void pipelineWritesIntoMemoryFromTheRealAllocator() {
        int ticks = 10_000;

        // Closed last (declared first): the pipeline must shut down before the memory is released.
        try (OffHeapMemoryAllocation allocation = new OffHeapMemoryAllocation()) {
            allocation.allocateMemory();
            OffHeapFloatStorage storage = new OffHeapFloatStorage(allocation.getAllocatedSegment());

            long written;
            long rejected;
            try (TickIngestionPipeline pipeline =
                         new TickIngestionPipeline(storage::insert, 1024)) {
                for (int i = 0; i < ticks; i++) {
                    StoredMarketData d = ReferenceTickFactory.create(i);
                    pipeline.publish(d.timestamp(), d.bid(), d.ask(), d.bidQty(), d.askQty());
                }
                pipeline.awaitProcessed(ticks);
                written = pipeline.writtenCount();
                rejected = pipeline.rejectedCount();
            }

            // If the arena were still confined, every insert would fail on the consumer thread
            // and show up here as rejected ticks.
            assertEquals(0, rejected, "consumer thread could not write; is the arena shared?");
            assertEquals(ticks, written);
            assertEquals(ticks, storage.getTotalWritten());

            for (long seq = storage.getOldestSequence(); seq < ticks; seq++) {
                assertEquals(ReferenceTickFactory.create(seq),
                        storage.readBySequence(seq).orElseThrow(),
                        "mismatch at sequence " + seq);
            }
        }
    }
}