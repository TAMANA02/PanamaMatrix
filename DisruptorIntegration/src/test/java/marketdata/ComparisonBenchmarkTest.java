package marketdata;

import com.lmax.disruptor.BlockingWaitStrategy;
import com.lmax.disruptor.BusySpinWaitStrategy;
import com.lmax.disruptor.SleepingWaitStrategy;
import com.lmax.disruptor.WaitStrategy;
import com.lmax.disruptor.YieldingWaitStrategy;
import org.HdrHistogram.Histogram;
import org.HdrHistogram.SingleWriterRecorder;
import org.junit.jupiter.api.Test;
import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;

import java.lang.foreign.Arena;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class ComparisonBenchmarkTest {

    private static final int RING_SIZE = 1 << 14;
    private static final int STORAGE_SLOTS = 1 << 20;
    private static final int WARMUP = 100_000;
    private static final int MEASURED = 200_000;
    private static final long RATE = 100_000;                 // ticks per second for latency runs
    private static final int THROUGHPUT_TICKS = 2_000_000;
    private static final int RUNS = 3;
    private static final long MAX_NANOS = 60_000_000_000L;

    private record QueueTick(long ts, float bid, float ask, long bq, long aq, long publishNanos) { }

    private static final QueueTick POISON = new QueueTick(-1, 0, 0, 0, 0, 0);

    private static final class Data {
        final long[] ts; final float[] bid; final float[] ask; final long[] bq; final long[] aq;

        Data(int n) {
            ts = new long[n]; bid = new float[n]; ask = new float[n]; bq = new long[n]; aq = new long[n];
            for (int i = 0; i < n; i++) {
                StoredMarketData d = ReferenceTickFactory.create(i);
                ts[i] = d.timestamp(); bid[i] = d.bid(); ask[i] = d.ask();
                bq[i] = d.bidQty(); aq[i] = d.askQty();
            }
        }
    }

    private static void paceUntil(long deadline) {
        while (System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }

    // ---------------- Disruptor latency ----------------

    private static Histogram disruptorLatency(Arena arena, WaitStrategy ws, Data d) {
        int total = WARMUP + MEASURED;
        SingleWriterRecorder rec = new SingleWriterRecorder(MAX_NANOS, 3);
        OffHeapFloatStorage storage = new OffHeapFloatStorage(arena.allocate(32L * STORAGE_SLOTS, 64));

        try (TickIngestionPipeline p = new TickIngestionPipeline(storage::insert, RING_SIZE, rec, ws)) {
            for (int i = 0; i < WARMUP; i++) {
                p.publish(d.ts[i], d.bid[i], d.ask[i], d.bq[i], d.aq[i]);
            }
            p.awaitProcessed(WARMUP);
            rec.reset();

            long interval = 1_000_000_000L / RATE;
            long next = System.nanoTime();
            for (int i = WARMUP; i < total; i++) {
                paceUntil(next);
                p.publish(d.ts[i], d.bid[i], d.ask[i], d.bq[i], d.aq[i]);
                next += interval;
            }
            p.awaitProcessed(total);
            assertEquals(0, p.rejectedCount());
        }
        return rec.getIntervalHistogram();
    }

    // ---------------- ArrayBlockingQueue latency ----------------

    private static Histogram queueLatency(Arena arena, Data d) throws InterruptedException {
        int total = WARMUP + MEASURED;
        SingleWriterRecorder rec = new SingleWriterRecorder(MAX_NANOS, 3);
        OffHeapFloatStorage storage = new OffHeapFloatStorage(arena.allocate(32L * STORAGE_SLOTS, 64));
        ArrayBlockingQueue<QueueTick> queue = new ArrayBlockingQueue<>(RING_SIZE);
        AtomicLong processed = new AtomicLong();

        Thread consumer = new Thread(() -> {
            try {
                while (true) {
                    QueueTick t = queue.take();
                    if (t == POISON) {
                        return;
                    }
                    storage.insert(t.ts(), t.bid(), t.ask(), t.bq(), t.aq());
                    long nanos = System.nanoTime() - t.publishNanos();
                    rec.recordValue(Math.max(0L, Math.min(nanos, MAX_NANOS)));
                    processed.incrementAndGet();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        consumer.start();

        for (int i = 0; i < WARMUP; i++) {
            queue.put(new QueueTick(d.ts[i], d.bid[i], d.ask[i], d.bq[i], d.aq[i], System.nanoTime()));
        }
        while (processed.get() < WARMUP) {
            Thread.onSpinWait();
        }
        rec.reset();

        long interval = 1_000_000_000L / RATE;
        long next = System.nanoTime();
        for (int i = WARMUP; i < total; i++) {
            paceUntil(next);
            queue.put(new QueueTick(d.ts[i], d.bid[i], d.ask[i], d.bq[i], d.aq[i], System.nanoTime()));
            next += interval;
        }
        while (processed.get() < total) {
            Thread.onSpinWait();
        }
        queue.put(POISON);
        consumer.join();
        return rec.getIntervalHistogram();
    }

    // ---------------- ArrayBlockingQueue throughput ----------------

    private static double queueThroughput(Arena arena, int ticks) throws InterruptedException {
        OffHeapFloatStorage storage = new OffHeapFloatStorage(arena.allocate(32L * STORAGE_SLOTS, 64));
        ArrayBlockingQueue<QueueTick> queue = new ArrayBlockingQueue<>(RING_SIZE);

        Thread consumer = new Thread(() -> {
            try {
                while (true) {
                    QueueTick t = queue.take();
                    if (t == POISON) {
                        return;
                    }
                    storage.insert(t.ts(), t.bid(), t.ask(), t.bq(), t.aq());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        consumer.start();

        long start = System.nanoTime();
        for (int i = 0; i < ticks; i++) {
            float bid = 2450.0f + (i % 10_000) * 0.01f;
            queue.put(new QueueTick(1_733_900_000_000L + i * 1000L, bid, bid + 0.05f,
                    100 + (i % 4901), 150 + (i % 4801), 0));
        }
        queue.put(POISON);
        consumer.join();
        long elapsed = System.nanoTime() - start;

        assertEquals(ticks, storage.getTotalWritten());
        return ticks / (elapsed / 1_000_000_000.0);
    }

    // ---------------- the test ----------------

    private static String us(long nanos) {
        return String.format("%.2f", nanos / 1000.0);
    }

    private static void printRow(String name, Histogram h) {
        System.out.printf("%-22s %9s %9s %9s %9s%n", name,
                us(h.getValueAtPercentile(50)), us(h.getValueAtPercentile(99)),
                us(h.getValueAtPercentile(99.9)), us(h.getMaxValue()));
        assertEquals(MEASURED, h.getTotalCount());
    }

    @Test
    void compareDisruptorStrategiesWithBlockingQueue() throws Exception {
        Data data = new Data(WARMUP + MEASURED);

        Map<String, Supplier<WaitStrategy>> strategies = new LinkedHashMap<>();
        strategies.put("Disruptor BusySpin", BusySpinWaitStrategy::new);
        strategies.put("Disruptor Yielding", YieldingWaitStrategy::new);
        strategies.put("Disruptor Sleeping", SleepingWaitStrategy::new);
        strategies.put("Disruptor Blocking", BlockingWaitStrategy::new);

        try (Arena arena = Arena.ofShared()) {
            System.out.println("\n===== LATENCY, PUBLISH TO WRITE (microseconds) =====");
            System.out.println("Paced at " + RATE + " ticks/s, " + MEASURED + " ticks measured after "
                    + WARMUP + " warm-up");
            System.out.printf("%-22s %9s %9s %9s %9s%n", "Contestant", "p50", "p99", "p99.9", "max");

            for (Map.Entry<String, Supplier<WaitStrategy>> e : strategies.entrySet()) {
                printRow(e.getKey(), disruptorLatency(arena, e.getValue().get(), data));
            }
            printRow("ArrayBlockingQueue", queueLatency(arena, data));

            // Throughput of the queue baseline; compare it with the Step 7 table.
            queueThroughput(arena, WARMUP * 5);          // warm-up, discarded
            double[] results = new double[RUNS];
            for (int r = 0; r < RUNS; r++) {
                results[r] = queueThroughput(arena, THROUGHPUT_TICKS) / 1_000_000.0;
                assertTrue(results[r] > 0);
            }
            double[] sorted = results.clone();
            Arrays.sort(sorted);

            System.out.println("\n===== ArrayBlockingQueue THROUGHPUT (million ticks/s) =====");
            System.out.printf("run 1 %.2f, run 2 %.2f, run 3 %.2f, median %.2f%n",
                    results[0], results[1], results[2], sorted[RUNS / 2]);
            System.out.println("Environment: " + System.getProperty("java.vm.name")
                    + " " + System.getProperty("java.version")
                    + ", " + System.getProperty("os.name")
                    + ", " + Runtime.getRuntime().availableProcessors() + " CPUs");
            System.out.println("===========================================================");
        }
    }
}