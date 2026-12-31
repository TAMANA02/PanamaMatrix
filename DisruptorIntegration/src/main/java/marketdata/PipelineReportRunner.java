package marketdata;

import com.lmax.disruptor.BlockingWaitStrategy;
import com.lmax.disruptor.BusySpinWaitStrategy;
import com.lmax.disruptor.SleepingWaitStrategy;
import com.lmax.disruptor.WaitStrategy;
import com.lmax.disruptor.YieldingWaitStrategy;
import org.HdrHistogram.Histogram;
import org.HdrHistogram.SingleWriterRecorder;
import storage.numeric.OffHeapFloatStorage;

import java.lang.foreign.Arena;

/**
 * Replays synthetic ticks through the Disruptor pipeline and prints a throughput and latency report.
 *
 * Arguments (both optional): [ticks] [busyspin|yielding|sleeping|blocking]
 */
public final class PipelineReportRunner {

    private static final int RING_SIZE = 1 << 14;
    private static final int STORAGE_SLOTS = 1 << 20;
    private static final int WARMUP_TICKS = 200_000;
    private static final long LATENCY_RATE = 100_000;          // ticks per second for the latency run
    private static final int LATENCY_TICKS = 200_000;
    private static final long MAX_NANOS = 60_000_000_000L;

    private PipelineReportRunner() { }

    public static void main(String[] args) {
        int ticks = args.length > 0 ? Integer.parseInt(args[0]) : 2_000_000;
        String strategyName = args.length > 1 ? args[1].toLowerCase() : "yielding";

        try (Arena arena = Arena.ofShared()) {
            // Warm-up, discarded: lets the JIT compile the hot path.
            runThroughput(arena, newStrategy(strategyName), WARMUP_TICKS);

            double perSecond = runThroughput(arena, newStrategy(strategyName), ticks);
            Histogram h = runLatency(arena, newStrategy(strategyName));

            System.out.println();
            System.out.println("================ PIPELINE REPORT ================");
            System.out.println("Wait strategy : " + strategyName);
            System.out.println("Ring size     : " + RING_SIZE);
            System.out.printf("Throughput    : %.2f million ticks/s (%d ticks, unpaced, end to end)%n",
                    perSecond / 1_000_000.0, ticks);
            System.out.println("Latency (publish to write), paced at " + LATENCY_RATE + " ticks/s,"
                    + " " + h.getTotalCount() + " ticks:");
            System.out.printf("  p50 %s us, p99 %s us, p99.9 %s us, max %s us%n",
                    us(h.getValueAtPercentile(50)), us(h.getValueAtPercentile(99)),
                    us(h.getValueAtPercentile(99.9)), us(h.getMaxValue()));
            System.out.println("Environment   : " + System.getProperty("java.vm.name")
                    + " " + System.getProperty("java.version")
                    + ", " + System.getProperty("os.name")
                    + ", " + Runtime.getRuntime().availableProcessors() + " CPUs");
            System.out.println("=================================================");
        }
    }

    private static WaitStrategy newStrategy(String name) {
        return switch (name) {
            case "busyspin" -> new BusySpinWaitStrategy();
            case "yielding" -> new YieldingWaitStrategy();
            case "sleeping" -> new SleepingWaitStrategy();
            case "blocking" -> new BlockingWaitStrategy();
            default -> throw new IllegalArgumentException(
                    "Unknown strategy '" + name + "'. Use busyspin, yielding, sleeping or blocking.");
        };
    }

    private static OffHeapFloatStorage newStorage(Arena arena) {
        return new OffHeapFloatStorage(arena.allocate(32L * STORAGE_SLOTS, 64));
    }

    private static void publishTick(TickIngestionPipeline pipeline, int i) {
        float bid = 2450.0f + (i % 10_000) * 0.01f;
        pipeline.publish(
                1_733_900_000_000L + i * 1000L,
                bid,
                bid + 0.05f,
                100 + (i % 4901),
                150 + (i % 4801));
    }

    private static double runThroughput(Arena arena, WaitStrategy ws, int ticks) {
        OffHeapFloatStorage storage = newStorage(arena);
        try (TickIngestionPipeline pipeline =
                     new TickIngestionPipeline(storage::insert, RING_SIZE, null, ws)) {
            long start = System.nanoTime();
            for (int i = 0; i < ticks; i++) {
                publishTick(pipeline, i);
            }
            pipeline.awaitProcessed(ticks);
            long elapsed = System.nanoTime() - start;

            if (pipeline.rejectedCount() != 0) {
                throw new IllegalStateException(pipeline.rejectedCount() + " ticks were rejected");
            }
            return ticks / (elapsed / 1_000_000_000.0);
        }
    }

    private static Histogram runLatency(Arena arena, WaitStrategy ws) {
        SingleWriterRecorder recorder = new SingleWriterRecorder(MAX_NANOS, 3);
        OffHeapFloatStorage storage = newStorage(arena);

        try (TickIngestionPipeline pipeline =
                     new TickIngestionPipeline(storage::insert, RING_SIZE, recorder, ws)) {
            for (int i = 0; i < WARMUP_TICKS; i++) {
                publishTick(pipeline, i);
            }
            pipeline.awaitProcessed(WARMUP_TICKS);
            recorder.reset();

            long interval = 1_000_000_000L / LATENCY_RATE;
            long next = System.nanoTime();
            for (int i = 0; i < LATENCY_TICKS; i++) {
                while (System.nanoTime() < next) {
                    Thread.onSpinWait();
                }
                publishTick(pipeline, WARMUP_TICKS + i);
                next += interval;
            }
            pipeline.awaitProcessed(WARMUP_TICKS + LATENCY_TICKS);
        }
        return recorder.getIntervalHistogram();
    }

    private static String us(long nanos) {
        return String.format("%.2f", nanos / 1000.0);
    }
}