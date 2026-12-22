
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

- `TickIngestionPipelineTest`
    - Verifies tick ingestion and ordering.
    - Verifies integration with off-heap storage.
- `GeneratorReplayTest`
    - Compares direct insertion with Disruptor insertion.
    - Verifies circular storage retains the newest ticks.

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
