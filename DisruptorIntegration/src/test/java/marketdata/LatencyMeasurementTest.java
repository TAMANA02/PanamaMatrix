package marketdata;

import org.HdrHistogram.Histogram;
import org.HdrHistogram.SingleWriterRecorder;
import org.junit.jupiter.api.Test;
import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;

import java.lang.foreign.Arena;

import static org.junit.jupiter.api.Assertions.*;

class LatencyMeasurementTest {

    private static final int RING_SIZE = 1 << 14;          // 16,384 slots
    private static final int STORAGE_SLOTS = 1 << 20;      // 1,048,576 slots, 32 MB
    private static final int WARMUP_TICKS = 200_000;
    private static final int MEASURED_TICKS = 300_000;
    private static final long TICKS_PER_SECOND = 100_000;  // pacing, keeps the ring nearly empty

    private static String us(long nanos) {
        return String.format("%.2f", nanos / 1000.0);
    }

    @Test
    void measurePublishToWriteLatencyAtSteadyRate() {
        int total = WARMUP_TICKS + MEASURED_TICKS;

        // Build all ticks first, so tick creation is not part of the measurement.
        long[] ts = new long[total];
        float[] bid = new float[total];
        float[] ask = new float[total];
        long[] bq = new long[total];
        long[] aq = new long[total];
        for (int i = 0; i < total; i++) {
            StoredMarketData d = ReferenceTickFactory.create(i);
            ts[i] = d.timestamp();
            bid[i] = d.bid();
            ask[i] = d.ask();
            bq[i] = d.bidQty();
            aq[i] = d.askQty();
        }

        SingleWriterRecorder recorder = new SingleWriterRecorder(60_000_000_000L, 3);

        try (Arena arena = Arena.ofShared()) {
            OffHeapFloatStorage storage =
                    new OffHeapFloatStorage(arena.allocate(32L * STORAGE_SLOTS, 64));

            try (TickIngestionPipeline pipeline =
                         new TickIngestionPipeline(storage::insert, RING_SIZE, recorder)) {

                // 1. Warm-up: lets the JIT compile the hot path. Results are discarded.
                for (int i = 0; i < WARMUP_TICKS; i++) {
                    pipeline.publish(ts[i], bid[i], ask[i], bq[i], aq[i]);
                }
                pipeline.awaitProcessed(WARMUP_TICKS);
                recorder.reset();

                // 2. Measured run, paced at TICKS_PER_SECOND.
                long interval = 1_000_000_000L / TICKS_PER_SECOND;
                long next = System.nanoTime();
                for (int i = WARMUP_TICKS; i < total; i++) {
                    while (System.nanoTime() < next) {
                        Thread.onSpinWait();
                    }
                    pipeline.publish(ts[i], bid[i], ask[i], bq[i], aq[i]);
                    next += interval;
                }
                pipeline.awaitProcessed(total);

                assertEquals(0, pipeline.rejectedCount(), "no tick should be rejected");
            }

            Histogram h = recorder.getIntervalHistogram();

            System.out.println("\n===== PUBLISH-TO-WRITE LATENCY (microseconds) =====");
            System.out.println("Ticks measured : " + h.getTotalCount());
            System.out.println("Pacing         : " + TICKS_PER_SECOND + " ticks/s");
            System.out.println("Ring size      : " + RING_SIZE + ", wait strategy: Yielding");
            System.out.println("min   : " + us(h.getMinValue()));
            System.out.println("mean  : " + us((long) h.getMean()));
            System.out.println("p50   : " + us(h.getValueAtPercentile(50)));
            System.out.println("p90   : " + us(h.getValueAtPercentile(90)));
            System.out.println("p99   : " + us(h.getValueAtPercentile(99)));
            System.out.println("p99.9 : " + us(h.getValueAtPercentile(99.9)));
            System.out.println("max   : " + us(h.getMaxValue()));
            System.out.println("Environment    : " + System.getProperty("java.vm.name")
                    + " " + System.getProperty("java.version")
                    + ", " + System.getProperty("os.name")
                    + ", " + Runtime.getRuntime().availableProcessors() + " CPUs");
            System.out.println("===================================================");

            assertEquals(MEASURED_TICKS, h.getTotalCount());
            assertTrue(h.getValueAtPercentile(50) > 0, "median latency should be positive");
        }
    }
}