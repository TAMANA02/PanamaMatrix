
package marketdata;

import org.junit.jupiter.api.Test;
import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;


import java.lang.foreign.Arena;

import static org.junit.jupiter.api.Assertions.*;

class GeneratorReplayTest {

    private static OffHeapFloatStorage newStorage(
            Arena arena, int capacity) {

        return new OffHeapFloatStorage(
                arena.allocate(32L * capacity, 64)
        );
    }

    @Test
    void pipelineProducesSameDataAsDirectInsertion() {

        int ticks = 10_000;

        try (Arena arena = Arena.ofShared()) {

            // First path: direct insertion.
            OffHeapFloatStorage direct =
                    newStorage(arena, 16_384);

            for (long i = 0; i < ticks; i++) {
                StoredMarketData data = ReferenceTickFactory.create(i);
                direct.insert(
                        data.timestamp(),
                        data.bid(),
                        data.ask(),
                        data.bidQty(),
                        data.askQty()
                );
            }

            // Second path: insertion through Disruptor.
            OffHeapFloatStorage viaPipeline =
                    newStorage(arena, 16_384);

            try (TickIngestionPipeline pipeline =
                         new TickIngestionPipeline(
                                 viaPipeline::insert, 1024)) {

                GeneratorReplayProducer.replay(
                        pipeline, 0, ticks
                );

                assertEquals(
                        ticks, pipeline.publishedCount()
                );
            }

            assertEquals(ticks, viaPipeline.getTotalWritten());

            assertEquals(
                    direct.getStoredCount(),
                    viaPipeline.getStoredCount()
            );

            // Compare every generated tick.
            for (long i = 0; i < ticks; i++) {

                StoredMarketData expected =
                        direct.readBySequence(i).orElseThrow();

                StoredMarketData actual =
                        viaPipeline.readBySequence(i).orElseThrow();

                assertEquals(
                        expected,
                        actual,
                        "Mismatch at sequence " + i
                );
            }
        }
    }

    @Test
    void circularStorageKeepsNewestGeneratedTicks() {

        int capacity = 4_096;
        int ticks = 10_000;

        try (Arena arena = Arena.ofShared()) {

            OffHeapFloatStorage storage =
                    newStorage(arena, capacity);

            try (TickIngestionPipeline pipeline =
                         new TickIngestionPipeline(
                                 storage::insert, 1024)) {

                GeneratorReplayProducer.replay(
                        pipeline, 0, ticks
                );
            }

            assertEquals(ticks, storage.getTotalWritten());
            assertEquals(capacity, storage.getStoredCount());

            assertEquals(
                    ticks - capacity,
                    storage.getOldestSequence()
            );

            for (long seq = storage.getOldestSequence();
                 seq < ticks; seq++) {

                StoredMarketData actual =
                        storage.readBySequence(seq).orElseThrow();

                StoredMarketData expected =
                        ReferenceTickFactory.create(seq);

                assertEquals(
                        expected,
                        actual,
                        "Mismatch at sequence " + seq
                );
            }
        }
    }
}
