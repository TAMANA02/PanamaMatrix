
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

In progress.
