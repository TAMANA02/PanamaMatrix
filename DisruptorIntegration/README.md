
# DisruptorIntegration

Module 4 of PanamaMatrix implements low-latency market-data ingestion using the LMAX Disruptor and Module 1's OffHeapFloatStorage.

## Architecture

Market Data Producer → Disruptor Ring Buffer → StorageWriter → OffHeapFloatStorage

## Build Instructions

First, install Module 1:

```bash
cd OffHeapEngine
mvn clean install -DskipTests
```

Then build and test Module 4:

```bash
cd DisruptorIntegration
mvn clean test
```

## Components

- `TickEvent` – Holds market tick data.
- `TickSink` – Defines the storage insertion contract.
- `StorageWriter` – Consumes events and writes them to storage.
- `TickIngestionPipeline` – Manages the Disruptor ring buffer.
- `GeneratorReplayProducer` – Replays deterministic market data.
- `ReferenceTickFactory` – Creates reference data for testing.

## Tests

The module contains 10 automated tests:

| Test Class | Tests | Description |
|---|---:|---|
| `TickIngestionPipelineTest` | 2 | Verifies tick ingestion, ordering, backpressure and circular storage behaviour. |
| `GeneratorReplayTest` | 2 | Compares direct insertion with Disruptor insertion and verifies replay correctness. |
| `LatencyMeasurementTest` | 1 | Measures publish-to-write latency using HdrHistogram. |
| `ThroughputBenchmarkTest` | 1 | Benchmarks four Disruptor wait strategies. |
| `ComparisonBenchmarkTest` | 1 | Compares Disruptor with ArrayBlockingQueue. |
| `AllocationCheckTest` | 1 | Compares per-tick memory allocation and GC metrics. |
| `RealAllocatorIntegrationTest` | 1 | Verifies 10,000 ticks through Module 1's real shared-memory allocator and checks read-back correctness. |
| `SafeReadTest` | 1 | A concurrent reader verifies bid and ask values for every slot covered by `writtenCount()` while the pipeline is running. |

**Total: 10 tests — all passing.**

## Safe-read rule

While the pipeline is running, the storage's own counters
(`getTotalWritten()`, `getStoredCount()`, and `getOldestSequence()`)
are plain fields and must not be read from another thread.

A reader may read slot `i` through `getBidPricesView()` and
`getAskPricesView()` once `pipeline.writtenCount() > i`,
provided the storage has not wrapped (its capacity must be
larger than the number of ticks being processed).

The consumer increments the atomic `writtenCount` only after
`insert(...)` returns. This provides the memory-ordering signal
that allows the reader to see the completed bid and ask writes.

`SafeReadTest` checks this behaviour with a concurrent reader
processing 200,000 ticks.

After the storage can wrap, or when using `readBySequence()`
or `readContiguousBatch()`, read only after `pipeline.close()`
has returned.


## Measurements

## Latency (publish-to-write)

Measured using HdrHistogram with 300,000 measured ticks after 200,000 warm-up ticks, paced at 100,000 ticks/second.

**Configuration:**
- Ring size: 16,384
- Wait strategy: YieldingWaitStrategy
- Storage: 32 MB off-heap memory
- Arena: Shared
- Measurement: Producer publish timestamp to completion of storage insertion

**Benchmark results (microseconds):**

| Percentile / Metric | Run 1 | Run 2 | Run 3 |
|---|---:|---:|---:|
| Mean | 0.31 | 0.34 | 0.55 |
| p50 | 0.20 | 0.30 | 0.20 |
| p90 | 0.30 | 0.30 | 0.30 |
| p99 | 0.60 | 0.60 | 0.70 |
| p99.9 | 22.61 | 22.91 | 67.01 |
| Maximum | 230.02 | 243.07 | 881.66 |

**Environment:**
- JVM: Java HotSpot 64-Bit Server VM 25.0.5.1
- OS: Windows 11
- Available processors: 12

All three benchmark runs completed successfully, measuring 300,000 ticks each with no rejected ticks.

Results vary due to operating-system scheduling and background activity. The median and p99 latency remained relatively stable across runs.


## Throughput Benchmark (End-to-End)

Measured the complete ingestion pipeline:

Producer → Disruptor Ring Buffer → Consumer → Off-Heap Storage

### Benchmark configuration

- Ring buffer size: 16,384
- Warm-up: 500,000 ticks per strategy
- Measured runs: 3 per strategy
- Ticks per measured run: 2,000,000
- Storage allocation: 32 MB
- Storage capacity: 1,048,576 observations
- Storage mode: Circular reuse after reaching capacity
- Wait strategies: BusySpin, Yielding, Sleeping, Blocking

### Results

Throughput is reported in million ticks per second.
The median is calculated from three measured runs.

| Wait Strategy | Run 1 | Run 2 | Run 3 | Median |
|---|---:|---:|---:|---:|
| BusySpin | 10.64 | 10.22 | 15.97 | 10.64 |
| Yielding | 9.94 | 9.56 | 9.93 | 9.93 |
| Sleeping | 8.95 | 11.84 | 6.77 | 8.95 |
| Blocking | 4.60 | 5.44 | 7.82 | 5.44 |

### Environment

- JVM: Java HotSpot 64-Bit Server VM 25.0.5.1
- OS: Windows 11
- Available processors reported by JVM: 12
- CPU: AMD Ryzen 5 5500U
- RAM: 16 GB

### Observations

- BusySpin achieved the highest median throughput at 10.64 million ticks/s.
- Yielding achieved 9.93 million ticks/s, close to BusySpin.
- Sleeping achieved 8.95 million ticks/s.
- Blocking achieved 5.44 million ticks/s.
- BusySpin provides high throughput at the cost of higher CPU consumption.
- Blocking reduces active CPU usage while waiting but had the lowest throughput in this benchmark.

These results represent this machine and benchmark configuration, not universal performance guarantees.


## Comparison with ArrayBlockingQueue

Compared the Disruptor pipeline against Java's standard ArrayBlockingQueue using the same OffHeapFloatStorage write.

### Latency comparison

Pacing rate: 100,000 ticks/s  
Warm-up: 100,000 ticks  
Measured ticks: 200,000 per implementation

| Contestant | p50 (µs) | p99 (µs) | p99.9 (µs) | Max (µs) |
|---|---:|---:|---:|---:|
| Disruptor BusySpin | 0.10 | 0.60 | 21.81 | 248.06 |
| Disruptor Yielding | 0.30 | 0.60 | 476.42 | 3475.46 |
| Disruptor Sleeping | 0.30 | 1604.61 | 1948.67 | 2709.50 |
| Disruptor Blocking | 8.50 | 22.70 | 39.42 | 237.44 |
| ArrayBlockingQueue | 8.41 | 115.52 | 1422.34 | 3260.42 |

### Throughput comparison

Throughput is measured in million ticks per second.

| Implementation | Median throughput |
|---|---:|
| Disruptor BusySpin | 9.82 |
| Disruptor Yielding | 12.47 |
| Disruptor Sleeping | 10.85 |
| Disruptor Blocking | 8.83 |
| ArrayBlockingQueue | 9.42 |

ArrayBlockingQueue throughput was measured using three runs of 2,000,000 ticks each, after a warm-up run.

### Observations

- BusySpin achieved the lowest median latency at 0.10 µs.
- Yielding achieved the highest throughput at 12.47 million ticks/s.
- Sleeping showed higher tail latency due to consumer wake-up delays.
- ArrayBlockingQueue achieved 9.42 million ticks/s.
- The Disruptor uses preallocated ring-buffer slots and sequence-based coordination, while ArrayBlockingQueue uses locking and allocates a QueueTick object for every tick.

Note: Latency timestamp boundaries differ slightly. The Disruptor timestamp is recorded after ring-slot claim, while ArrayBlockingQueue timestamps before queue.put(). Results are specific to this test environment.

### Environment

- CPU: AMD Ryzen 5 5500U
- RAM: 16 GB
- JVM: Java HotSpot 64-Bit Server VM 25.0.5.1
- OS: Windows 11
- Available processors: 12


## Allocation Check (1,000,000 measured ticks, ZGC)

| Implementation | Bytes allocated per tick | GC cycles | GC time (ms) |
|---|---:|---:|---:|
| Disruptor | 0.0 | 0 | 0 |
| ArrayBlockingQueue | 62.6 | 0 | 0 |

The Disruptor ring-buffer events are preallocated, resulting in almost zero
per-tick allocation during the measured run. ArrayBlockingQueue creates
a QueueTick object for each tick, resulting in higher allocation.

Measured using JVM per-thread allocation counters and Java Flight Recorder (JFR).

JFR recording: `target/allocation-check.jfr`

Environment: Java 25.0.5.1, Windows 11, 12 CPUs, ZGC.

## Run the report
Prints a throughput and latency report for one wait strategy (default: yielding, 2,000,000 ticks):

    mvn compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java -Dexec.mainClass=marketdata.PipelineReportRunner
    mvn compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java -Dexec.mainClass=marketdata.PipelineReportRunner -Dexec.args="5000000 busyspin"

The runner executes inside Maven's JVM, so it uses Maven's JVM flags. Set `MAVEN_OPTS` to
`-XX:+UseZGC --enable-native-access=ALL-UNNAMED` to match the test configuration. Results vary
between runs on a laptop and are not directly comparable with the benchmark tables above.
Supported wait strategies: `busyspin`, `yielding`, `sleeping` and `blocking`.

## GC pauses under a small heap

Both implementations were tested with ZGC, a 128 MB maximum heap,
and 10,000,000 measured ticks. A warm-up of 1,000,000 ticks was
performed before JFR recording started.

| Implementation | Throughput (M ticks/s) | GC cycles | Pause events | Max pause (ms) | p99 pause (ms) | Total pause (ms) | Allocation stalls |
|---|---:|---:|---:|---:|---:|---:|---:|
| Disruptor | 14.05 | 0 | 0 | — | — | — | 0 |
| ArrayBlockingQueue | 5.71 | 10 | 32 | 0.028 | 0.028 | 0.504 | 0 |

The Disruptor run recorded no GC cycles or pause events.
The ArrayBlockingQueue run recorded 10 GC cycles and 32 pause events.

JFR recordings:
- `target/gc-pause-disruptor.jfr`
- `target/gc-pause-queue.jfr`

Results include Maven JVM activity and are specific to the test machine.