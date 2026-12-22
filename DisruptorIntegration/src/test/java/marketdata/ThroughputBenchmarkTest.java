
package marketdata;

import com.lmax.disruptor.BlockingWaitStrategy;
import com.lmax.disruptor.BusySpinWaitStrategy;
import com.lmax.disruptor.SleepingWaitStrategy;
import com.lmax.disruptor.WaitStrategy;
import com.lmax.disruptor.YieldingWaitStrategy;
import org.junit.jupiter.api.Test;
import storage.numeric.OffHeapFloatStorage;

import java.lang.foreign.Arena;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class ThroughputBenchmarkTest {

    private static final int RING_SIZE = 1 << 14;
    private static final int STORAGE_SLOTS = 1 << 20;
    private static final int TICKS_PER_RUN = 2_000_000;
    private static final int WARMUP_TICKS = 500_000;
    private static final int RUNS = 3;

    /** Publishes as fast as possible and returns ticks per second for the whole pipeline. */
    private static double runOnce(Arena arena, WaitStrategy waitStrategy, int ticks) {
        OffHeapFloatStorage storage =
                new OffHeapFloatStorage(arena.allocate(32L * STORAGE_SLOTS, 64));

        try (TickIngestionPipeline pipeline = new TickIngestionPipeline(
                storage::insert, RING_SIZE, null, waitStrategy)) {

            long start = System.nanoTime();
            for (int i = 0; i < ticks; i++) {
                float bid = 2450.0f + (i % 10_000) * 0.01f;
                pipeline.publish(
                        1_733_900_000_000L + i * 1000L,
                        bid,
                        bid + 0.05f,
                        100 + (i % 4901),
                        150 + (i % 4801));
            }
            pipeline.awaitProcessed(ticks);
            long elapsed = System.nanoTime() - start;

            assertEquals(0, pipeline.rejectedCount(), "no tick should be rejected");
            assertEquals(ticks, pipeline.writtenCount());
            return ticks / (elapsed / 1_000_000_000.0);
        }
    }

    @Test
    void measureThroughputForEachWaitStrategy() {
        Map<String, Supplier<WaitStrategy>> strategies = new LinkedHashMap<>();
        strategies.put("BusySpin", BusySpinWaitStrategy::new);
        strategies.put("Yielding", YieldingWaitStrategy::new);
        strategies.put("Sleeping", SleepingWaitStrategy::new);
        strategies.put("Blocking", BlockingWaitStrategy::new);

        System.out.println("\n===== THROUGHPUT (million ticks/s, end to end) =====");
        System.out.println("Ring size " + RING_SIZE + ", " + TICKS_PER_RUN + " ticks per run, "
                + RUNS + " runs after warm-up");
        System.out.printf("%-10s %9s %9s %9s %9s%n", "Strategy", "run 1", "run 2", "run 3", "median");

        try (Arena arena = Arena.ofShared()) {
            for (Map.Entry<String, Supplier<WaitStrategy>> entry : strategies.entrySet()) {

                runOnce(arena, entry.getValue().get(), WARMUP_TICKS);

                double[] results = new double[RUNS];
                for (int r = 0; r < RUNS; r++) {
                    results[r] = runOnce(arena, entry.getValue().get(), TICKS_PER_RUN) / 1_000_000.0;
                    assertTrue(results[r] > 0);
                }

                double[] sorted = results.clone();
                Arrays.sort(sorted);
                System.out.printf("%-10s %9.2f %9.2f %9.2f %9.2f%n",
                        entry.getKey(), results[0], results[1], results[2], sorted[RUNS / 2]);
            }
        }

        System.out.println("Environment: " + System.getProperty("java.vm.name")
                + " " + System.getProperty("java.version")
                + ", " + System.getProperty("os.name")
                + ", " + Runtime.getRuntime().availableProcessors() + " CPUs");
        System.out.println("====================================================");
    }
}
