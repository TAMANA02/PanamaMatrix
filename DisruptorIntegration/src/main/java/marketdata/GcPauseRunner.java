package marketdata;

import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import storage.numeric.OffHeapFloatStorage;

import java.lang.foreign.Arena;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * Runs one implementation under a small heap and reports GC cycles and ZGC pause times from JFR.
 *
 * Arguments (both optional): [disruptor|queue] [ticks]
 */
public final class GcPauseRunner {

    private static final int RING_SIZE = 1 << 14;
    private static final int STORAGE_SLOTS = 1 << 20;
    private static final int WARMUP_TICKS = 1_000_000;

    private record QueueTick(long ts, float bid, float ask, long bq, long aq) { }

    private static final QueueTick POISON = new QueueTick(-1, 0, 0, 0, 0);

    private GcPauseRunner() { }

    public static void main(String[] args) throws Exception {
        String impl = args.length > 0 ? args[0].toLowerCase() : "disruptor";
        int ticks = args.length > 1 ? Integer.parseInt(args[1]) : 10_000_000;
        if (!impl.equals("disruptor") && !impl.equals("queue")) {
            throw new IllegalArgumentException("First argument must be 'disruptor' or 'queue'.");
        }

        Path jfrFile = Path.of("target", "gc-pause-" + impl + ".jfr");
        Files.createDirectories(jfrFile.getParent());

        double perSecond;
        try (Arena arena = Arena.ofShared()) {
            run(impl, arena, WARMUP_TICKS);                       // warm-up, not recorded

            try (Recording recording = new Recording(Configuration.getConfiguration("default"))) {
                recording.start();
                perSecond = run(impl, arena, ticks);
                recording.stop();
                recording.dump(jfrFile);
            }
        }

        List<Double> pausesMs = new ArrayList<>();
        long cycles = 0;
        long stalls = 0;
        try (RecordingFile file = new RecordingFile(jfrFile)) {
            while (file.hasMoreEvents()) {
                RecordedEvent e = file.readEvent();
                switch (e.getEventType().getName()) {
                    case "jdk.GCPhasePause" -> pausesMs.add(e.getDuration().toNanos() / 1_000_000.0);
                    case "jdk.GarbageCollection" -> cycles++;
                    case "jdk.ZAllocationStall" -> stalls++;
                    default -> { }
                }
            }
        }
        Collections.sort(pausesMs);

        System.out.println();
        System.out.println("================ GC PAUSE REPORT ================");
        System.out.println("Implementation : " + impl + ", " + ticks + " ticks, "
                + String.format("%.2f", perSecond / 1_000_000.0) + " million ticks/s");
        System.out.println("Max heap       : " + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " MB");
        System.out.println("GC in use      : " + ManagementFactory.getGarbageCollectorMXBeans().stream()
                .map(GarbageCollectorMXBean::getName).toList());
        System.out.println("GC cycles      : " + cycles);
        System.out.println("Pause events   : " + pausesMs.size());
        if (pausesMs.isEmpty()) {
            System.out.println("Pause (ms)     : none recorded");
        } else {
            double total = pausesMs.stream().mapToDouble(Double::doubleValue).sum();
            double p99 = pausesMs.get((int) Math.min(pausesMs.size() - 1, Math.ceil(pausesMs.size() * 0.99) - 1));
            System.out.printf("Pause (ms)     : max %.3f, p99 %.3f, total %.3f%n",
                    pausesMs.get(pausesMs.size() - 1), p99, total);
        }
        System.out.println("Alloc stalls   : " + stalls + " (ZGC allocation stalls)");
        System.out.println("JFR recording  : " + jfrFile.toAbsolutePath());
        System.out.println("Environment    : " + System.getProperty("java.vm.name")
                + " " + System.getProperty("java.version")
                + ", " + System.getProperty("os.name")
                + ", " + Runtime.getRuntime().availableProcessors() + " CPUs");
        System.out.println("=================================================");
    }

    private static double run(String impl, Arena arena, int ticks) throws InterruptedException {
        return impl.equals("disruptor") ? runDisruptor(arena, ticks) : runQueue(arena, ticks);
    }

    private static OffHeapFloatStorage newStorage(Arena arena) {
        return new OffHeapFloatStorage(arena.allocate(32L * STORAGE_SLOTS, 64));
    }

    private static double runDisruptor(Arena arena, int ticks) {
        OffHeapFloatStorage storage = newStorage(arena);
        long elapsed;
        try (TickIngestionPipeline pipeline = new TickIngestionPipeline(storage::insert, RING_SIZE)) {
            long start = System.nanoTime();
            for (int i = 0; i < ticks; i++) {
                float bid = 2450.0f + (i % 10_000) * 0.01f;
                pipeline.publish(1_733_900_000_000L + i * 1000L, bid, bid + 0.05f,
                        100 + (i % 4901), 150 + (i % 4801));
            }
            pipeline.awaitProcessed(ticks);
            elapsed = System.nanoTime() - start;
            if (pipeline.rejectedCount() != 0) {
                throw new IllegalStateException(pipeline.rejectedCount() + " ticks were rejected");
            }
        }
        return ticks / (elapsed / 1_000_000_000.0);
    }

    private static double runQueue(Arena arena, int ticks) throws InterruptedException {
        OffHeapFloatStorage storage = newStorage(arena);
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
                    100 + (i % 4901), 150 + (i % 4801)));
        }
        queue.put(POISON);
        consumer.join();
        long elapsed = System.nanoTime() - start;
        return ticks / (elapsed / 1_000_000_000.0);
    }
}