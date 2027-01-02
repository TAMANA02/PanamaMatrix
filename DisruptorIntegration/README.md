# DisruptorIntegration (Module 4): Low-Latency Tick Ingestion

Module 4 of PanamaMatrix. A producer publishes market ticks into an LMAX Disruptor ring buffer. A consumer thread
copies each tick into Module 1's off-heap storage (`storage.numeric.OffHeapFloatStorage`).

```text
Producer ──publish──▶ Ring buffer (preallocated TickEvent slots, on-heap)
                          │  onEvent(...)
                          ▼
                    StorageWriter ──insert(...)──▶ OffHeapFloatStorage (off-heap MemorySegment)
```

The ring buffer and its events are on the heap. The consumer **copies** the field values into off-heap memory, so
this path is not zero-copy.

## Summary of results

All numbers were measured on one laptop (see [Environment](#environment)). Details, configurations and limits are in
[Results](#results).

| Question | Finding |
|---|---|
| How fast is the pipeline end to end? | About 9–12 million ticks/s for BusySpin and Yielding (producer → ring buffer → consumer → off-heap write). At that rate, 100,000 derivatives take roughly 10 ms. |
| Latency, publish to write? | Median about 0.1–0.3 µs at 100,000 ticks/s (near the timer resolution on Windows), p99 about 0.6 µs. p99.9 varies between about 22 and 70 µs in the dedicated latency test. |
| Disruptor vs `ArrayBlockingQueue`? | Much lower latency and tail latency (BusySpin p50 0.10 vs 8.41 µs, p99 0.60 vs 115.52 µs). Throughput is comparable (9.42 for the queue vs 8.83–12.47 for the Disruptor). |
| Allocation per tick? | Disruptor 0.0 bytes, queue 62.6 bytes. |
| GC under a 128 MB heap (ZGC)? | Disruptor: no collections. Queue: 10 cycles, longest pause 0.028 ms. |
| Is it safe to read while it runs? | Yes under a documented rule, see [Safe-read rule](#safe-read-rule). |

## Quick start

Requires JDK 25 and Maven 3.9+. This module depends on `OffHeapEngine` (Module 1), so install that first.
Installing only builds a jar on your machine and changes no files.

```powershell
cd OffHeapEngine
mvn clean install -DskipTests
cd ..\DisruptorIntegration
mvn clean test
```

Expected: `BUILD SUCCESS`, 10 tests, 0 failures. Run one test class: `mvn test -Dtest=ThroughputBenchmarkTest`.
Benchmark tables are printed to the console (between the storage banners) and to
`target/surefire-reports/*-output.txt`.

## Structure

```text
DisruptorIntegration/
├── pom.xml
├── README.md
└── src/
    ├── main/java/marketdata/
    │   ├── TickSink.java                 storage contract (OffHeapFloatStorage::insert)
    │   ├── TickEvent.java                mutable, reusable ring-buffer slot (primitive fields)
    │   ├── StorageWriter.java            Disruptor handler; skips and counts rejected ticks
    │   ├── TickIngestionPipeline.java    builds the Disruptor; publish(), awaitProcessed(), close()
    │   ├── PipelineReportRunner.java     prints a throughput and latency report
    │   └── GcPauseRunner.java            compares GC cycles and ZGC pauses (Disruptor vs queue)
    └── test/java/marketdata/
        ├── ReferenceTickFactory.java     deterministic test ticks (same formulas as Module 1's dummy generator)
        ├── GeneratorReplayProducer.java  replays those ticks through the pipeline
        └── (test classes listed below)
```

## Design notes

- **Preallocated events:** `TickEvent` objects are created once and reused. Publishing fills existing fields, so it
  allocates nothing per tick.
- **Single producer, single writer** (`ProducerType.SINGLE`, one handler). `OffHeapFloatStorage` is not thread-safe,
  so exactly one thread writes to it.
- **Backpressure:** `ringBuffer.next()` waits when the ring is full. Ring size (a power of 2) is independent of the
  storage capacity.
- **Invalid ticks:** the storage rejects invalid data (for example `ask < bid`). `StorageWriter` skips and counts the
  tick, so one bad tick does not stop the consumer thread.
- **Shutdown:** `close()` calls `disruptor.shutdown()`, which waits until every published tick is consumed.
- **Latency timestamp:** `publishNanos` is set after the ring slot is claimed.
- **Memory:** Module 1's `OffHeapMemoryAllocation` now uses `Arena.ofShared()`, so the consumer thread can write to
  its segment. Most tests allocate their own shared arena, so they do not depend on Module 1's allocation size.

## Tests

| Test class | Tests | What it checks |
|---|---:|---|
| `TickIngestionPipelineTest` | 2 | 10,000 ticks arrive in order through a ring smaller than the data (backpressure); circular overwrite with the real storage keeps the newest ticks |
| `GeneratorReplayTest` | 2 | Replay through the pipeline leaves the storage identical to direct insertion; circular storage keeps the newest generated ticks |
| `RealAllocatorIntegrationTest` | 1 | 10,000 ticks through memory from Module 1's real allocator, read back identical |
| `SafeReadTest` | 1 | A concurrent reader sees correct bid and ask for every slot covered by `writtenCount()` while the pipeline runs |
| `LatencyMeasurementTest` | 1 | Publish-to-write latency with HdrHistogram |
| `ThroughputBenchmarkTest` | 1 | End-to-end throughput for four wait strategies |
| `ComparisonBenchmarkTest` | 1 | Latency per wait strategy vs an `ArrayBlockingQueue` baseline, plus the queue's throughput |
| `AllocationCheckTest` | 1 | Bytes allocated per tick for the pipeline and the queue |

**Total: 10 tests, all passing.** The benchmark tests assert only correctness and sanity checks (every tick measured,
none rejected, rates positive), except `AllocationCheckTest`, which also asserts allocation bounds. They do not
assert speeds, because those depend on the machine.

## Safe-read rule

While the pipeline runs, the storage's own counters (`getTotalWritten()`, `getStoredCount()`, `getOldestSequence()`)
are plain fields and must not be read from another thread. `readBySequence()` and `readContiguousBatch()` depend on
them.

A reader may read slot `i` through `getBidPricesView()` and `getAskPricesView()` once `pipeline.writtenCount() > i`,
provided the storage has not wrapped (its capacity is larger than the number of ticks processed). The consumer
increments the atomic `writtenCount` only after `insert(...)` returns, which is the memory-ordering signal.
`SafeReadTest` checks this with a concurrent reader on 200,000 ticks.

After the storage can wrap, or when using `readBySequence()` / `readContiguousBatch()`, read only after
`pipeline.close()` has returned.

## Results

Numbers come from one laptop with other applications open. Run-to-run and session-to-session variation is large:
for example, Yielding throughput was 9.93 in one session and 12.47 in another, and Blocking 5.44 vs 8.83. **Treat
differences of less than about 30% between strategies as noise.** Each table comes from a single session and setup;
do not mix numbers between tables.

### Latency, publish to write (dedicated latency test)

YieldingWaitStrategy, ring size 16,384, 32 MB storage, shared arena. 300,000 measured ticks after 200,000 warm-up
ticks, paced at 100,000 ticks/s. Three runs, no rejected ticks.

| Metric (µs) | Run 1 | Run 2 | Run 3 |
|---|---:|---:|---:|
| Mean | 0.31 | 0.34 | 0.55 |
| p50 | 0.20 | 0.30 | 0.20 |
| p90 | 0.30 | 0.30 | 0.30 |
| p99 | 0.60 | 0.60 | 0.70 |
| p99.9 | 22.61 | 22.91 | 67.01 |
| Max | 230.02 | 243.07 | 881.66 |

The median and p99 are stable across runs. `System.nanoTime()` ticks in steps of about 100 ns on Windows, so
values of 0.1–0.3 µs are at the clock's resolution. The p99.9 and max values are affected by operating-system
scheduling.

### Throughput, session 1 (`ThroughputBenchmarkTest`)

End to end, million ticks/s. Ring size 16,384, 500,000 warm-up ticks per strategy, three runs of 2,000,000 ticks,
storage capacity 1,048,576 (circular reuse after that).

| Wait strategy | Run 1 | Run 2 | Run 3 | Median |
|---|---:|---:|---:|---:|
| BusySpin | 10.64 | 10.22 | 15.97 | 10.64 |
| Yielding | 9.94 | 9.56 | 9.93 | 9.93 |
| Sleeping | 8.95 | 11.84 | 6.77 | 8.95 |
| Blocking | 4.60 | 5.44 | 7.82 | 5.44 |

Blocking was clearly the slowest here. BusySpin and Yielding are in the same range (the gap is smaller than
BusySpin's own run-to-run spread). Sleeping varied widely.

### Disruptor vs ArrayBlockingQueue, session 2 (`ComparisonBenchmarkTest`)

Both use the same `OffHeapFloatStorage` write. Latency: paced at 100,000 ticks/s, 100,000 warm-up ticks, 200,000
measured ticks each.

| Contestant | p50 (µs) | p99 (µs) | p99.9 (µs) | Max (µs) |
|---|---:|---:|---:|---:|
| Disruptor BusySpin | 0.10 | 0.60 | 21.81 | 248.06 |
| Disruptor Yielding | 0.30 | 0.60 | 476.42 | 3475.46 |
| Disruptor Sleeping | 0.30 | 1604.61 | 1948.67 | 2709.50 |
| Disruptor Blocking | 8.50 | 22.70 | 39.42 | 237.44 |
| ArrayBlockingQueue | 8.41 | 115.52 | 1422.34 | 3260.42 |

Throughput (million ticks/s, median of three runs of 2,000,000 ticks after warm-up):

| Implementation | Median |
|---|---:|
| Disruptor BusySpin | 9.82 |
| Disruptor Yielding | 12.47 |
| Disruptor Sleeping | 10.85 |
| Disruptor Blocking | 8.83 |
| ArrayBlockingQueue | 9.42 |

Observations:

- At 100,000 ticks/s a tick arrives every 10 µs. The spinning strategies (BusySpin, Yielding) have a median of
  about 0.1–0.3 µs. The queue and `BlockingWaitStrategy` have a median of about 8.4–8.5 µs, which is consistent
  with the cost of waking a parked thread between ticks.
- BusySpin's tail is much lower than the queue's (p99 0.60 vs 115.52 µs, p99.9 21.81 vs 1422.34 µs).
- Throughput is comparable: the queue falls within the Disruptor range. The Disruptor's advantage in this test is
  latency, not raw throughput. Both are probably limited by the shared per-tick off-heap write (a hypothesis, not
  measured separately).
- Sleeping's tail of about 1.6 ms is likely sleep granularity on Windows.
- The p99.9 and max values vary between runs and sessions, so do not read a ranking into them (for example,
  Yielding's p99.9 here is worse than Blocking's, which is not a general finding).
- Timestamp boundaries differ slightly: the Disruptor timestamp is taken after the slot claim, the queue's before
  `put()`. This slightly favors the Disruptor. The gap at p50 is far larger than that effect.

### Allocation (`AllocationCheckTest`)

1,000,000 measured ticks after warm-up, ZGC. Bytes per tick from JVM per-thread allocation counters (all threads).

| Implementation | Bytes allocated per tick | GC cycles | GC time (ms) |
|---|---:|---:|---:|
| Disruptor | 0.0 | 0 | 0 |
| ArrayBlockingQueue | 62.6 | 0 | 0 |

The events are preallocated, so the pipeline allocates essentially nothing per tick. The queue creates one
`QueueTick` per tick. This run is too small to trigger a collection (about 63 MB of queue garbage), so it shows an
allocation difference only. A JFR recording is saved at `target/allocation-check.jfr`.

### GC pauses under a small heap (`GcPauseRunner`)

ZGC, 128 MB maximum heap, 10,000,000 ticks, one run each, 1,000,000-tick warm-up before the JFR recording starts.

| Implementation | Throughput (M ticks/s) | GC cycles | Pause events | Max pause (ms) | p99 pause (ms) | Total pause (ms) | Allocation stalls |
|---|---:|---:|---:|---:|---:|---:|---:|
| Disruptor | 14.05 | 0 | 0 | n/a | n/a | n/a | 0 |
| ArrayBlockingQueue | 5.71 | 10 | 32 | 0.028 | 0.028 | 0.504 | 0 |

The Disruptor run triggered no collections, so there were no pauses to measure (this is not a pause of 0 ms from
fast collection). The queue (about 626 MB of garbage in a 128 MB heap) triggered 10 cycles, and ZGC's longest pause
was 0.028 ms, well below 1 ms. These runs execute inside Maven's JVM (`exec:java`) with a JFR recording active, so
their throughput is not comparable with the tables above. Recordings: `target/gc-pause-disruptor.jfr`,
`target/gc-pause-queue.jfr`.

## Run the reports

Throughput and latency report for one wait strategy (default `yielding`, 2,000,000 ticks):

```powershell
mvn compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=marketdata.PipelineReportRunner"
mvn compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=marketdata.PipelineReportRunner" "-Dexec.args=5000000 busyspin"
```

Supported strategies: `busyspin`, `yielding`, `sleeping`, `blocking`.

GC pause comparison (set the JVM flags first, since `exec:java` runs inside Maven's JVM):

```powershell
$env:MAVEN_OPTS = "-XX:+UseZGC -Xmx128m --enable-native-access=ALL-UNNAMED"
mvn compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=marketdata.GcPauseRunner" "-Dexec.args=disruptor 10000000"
mvn compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=marketdata.GcPauseRunner" "-Dexec.args=queue 10000000"
Remove-Item Env:MAVEN_OPTS
```

Without `MAVEN_OPTS`, the report runner uses Maven's default JVM flags (not ZGC), so its numbers are not directly
comparable with the test tables. A harmless warning about a lingering JFR thread can appear after the GC runner
finishes.

## Environment

- JVM: Java HotSpot 64-Bit Server VM 25.0.5.1
- OS: Windows 11
- CPU: AMD Ryzen 5 5500U (6 cores / 12 threads), laptop
- RAM: 16 GB
- Test flags: `--enable-native-access=ALL-UNNAMED -XX:+UseZGC`

## Limits and open items

- **Single machine and session:** results are specific to this laptop. Large variation between runs means small
  differences are not meaningful.
- **Allocation vs GC:** the allocation check shows no GC effect (no collections happened). Only the small-heap run
  shows collections and ZGC pauses, and it ran once per implementation.
- **Storage counters:** `OffHeapFloatStorage` counters are plain fields. Use the safe-read rule above.
- **Generator visibility:** Module 1's dummy generator is in `OffHeapEngine/src/test` and is not visible to other
  modules, so `ReferenceTickFactory` repeats its formulas. Update it if the generator changes.
- **Next step, depends on other modules:** connecting the pipeline to the pricing engines (Modules 2 and 3)
  and an end-to-end test (ingest, then price). Module 4's own scope (ingestion into off-heap storage,
  measurement, and the safe-read rule) is complete. The pricing side needs the SIMD and native interfaces
  from those modules to read from `MarketDataBatch` after the pipeline has shut down.