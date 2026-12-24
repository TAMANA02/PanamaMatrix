package marketdata;

import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import org.junit.jupiter.api.Test;
import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;

import java.lang.foreign.Arena;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class AllocationCheckTest {

    private static final int RING_SIZE = 1 << 14;
    private static final int STORAGE_SLOTS = 1 << 20;
    private static final int WARMUP = 200_000;
    private static final int MEASURED = 1_000_000;

    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    private record QueueTick(long ts, float bid, float ask, long bq, long aq, long publishNanos) { }

    private static final QueueTick POISON = new QueueTick(-1, 0, 0, 0, 0, 0);

    private record Result(double bytesPerTick, long gcCycles, long gcMillis) { }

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

    private static long[] gcStats() {
        long count = 0;
        long millis = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (gc.getCollectionCount() > 0) {
                count += gc.getCollectionCount();
            }
            if (gc.getCollectionTime() > 0) {
                millis += gc.getCollectionTime();
            }
        }
        return new long[]{count, millis};
    }

    private static Result result(long allocBefore, long allocAfter, long[] gcBefore, long[] gcAfter) {
        return new Result(
                (allocAfter - allocBefore) / (double) MEASURED,
                gcAfter[0] - gcBefore[0],
                gcAfter[1] - gcBefore[1]);
    }

    private static Result disruptorRun(Arena arena, Data d) {
        int total = WARMUP + MEASURED;
        OffHeapFloatStorage storage = new OffHeapFloatStorage(arena.allocate(32L * STORAGE_SLOTS, 64));

        try (TickIngestionPipeline p = new TickIngestionPipeline(storage::insert, RING_SIZE)) {
            for (int i = 0; i < WARMUP; i++) {
                p.publish(d.ts[i], d.bid[i], d.ask[i], d.bq[i], d.aq[i]);
            }
            p.awaitProcessed(WARMUP);

            long[] gc0 = gcStats();
            long a0 = THREADS.getTotalThreadAllocatedBytes();
            for (int i = WARMUP; i < total; i++) {
                p.publish(d.ts[i], d.bid[i], d.ask[i], d.bq[i], d.aq[i]);
            }
            p.awaitProcessed(total);
            long a1 = THREADS.getTotalThreadAllocatedBytes();
            long[] gc1 = gcStats();

            assertEquals(0, p.rejectedCount());
            return result(a0, a1, gc0, gc1);
        }
    }

    private static Result queueRun(Arena arena, Data d) throws InterruptedException {
        int total = WARMUP + MEASURED;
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
                    processed.incrementAndGet();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        consumer.start();

        for (int i = 0; i < WARMUP; i++) {
            queue.put(new QueueTick(d.ts[i], d.bid[i], d.ask[i], d.bq[i], d.aq[i], 0));
        }
        while (processed.get() < WARMUP) {
            Thread.onSpinWait();
        }

        long[] gc0 = gcStats();
        long a0 = THREADS.getTotalThreadAllocatedBytes();
        for (int i = WARMUP; i < total; i++) {
            queue.put(new QueueTick(d.ts[i], d.bid[i], d.ask[i], d.bq[i], d.aq[i], 0));
        }
        while (processed.get() < total) {
            Thread.onSpinWait();
        }
        long a1 = THREADS.getTotalThreadAllocatedBytes();
        long[] gc1 = gcStats();

        queue.put(POISON);
        consumer.join();
        return result(a0, a1, gc0, gc1);
    }

    private static void print(String name, Result r) {
        System.out.printf("%-20s %14.1f %12d %12d%n", name, r.bytesPerTick(), r.gcCycles(), r.gcMillis());
    }

    @Test
    void pipelineAllocatesAlmostNothingPerTick() throws Exception {
        Data data = new Data(WARMUP + MEASURED);
        Path jfrFile = Path.of("target", "allocation-check.jfr");
        Files.createDirectories(jfrFile.getParent());

        Result disruptor;
        Result queue;

        try (Recording recording = new Recording(Configuration.getConfiguration("default"));
             Arena arena = Arena.ofShared()) {
            recording.start();

            disruptor = disruptorRun(arena, data);
            queue = queueRun(arena, data);

            recording.stop();
            recording.dump(jfrFile);
        }

        System.out.println("\n===== ALLOCATION PER TICK (steady state, " + MEASURED + " ticks) =====");
        System.out.printf("%-20s %14s %12s %12s%n", "Implementation", "bytes/tick", "GC cycles", "GC ms");
        print("Disruptor", disruptor);
        print("ArrayBlockingQueue", queue);
        System.out.println("GC in use: " + ManagementFactory.getGarbageCollectorMXBeans().stream()
                .map(GarbageCollectorMXBean::getName).toList());
        System.out.println("JFR recording: " + jfrFile.toAbsolutePath());
        System.out.println("Environment: " + System.getProperty("java.vm.name")
                + " " + System.getProperty("java.version")
                + ", " + System.getProperty("os.name")
                + ", " + Runtime.getRuntime().availableProcessors() + " CPUs");
        System.out.println("==============================================================");

        assertTrue(disruptor.bytesPerTick() < 16.0,
                "Disruptor pipeline should allocate (almost) nothing per tick, was "
                        + disruptor.bytesPerTick());
        assertTrue(queue.bytesPerTick() > 32.0,
                "queue baseline allocates one QueueTick per tick, was " + queue.bytesPerTick());
        assertTrue(queue.bytesPerTick() > disruptor.bytesPerTick());
    }
}