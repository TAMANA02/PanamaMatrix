# Project Panama – Off-Heap Memory Implementation and Integration Guide

## 1. Purpose

This document explains how the different modules of the Project Panama quantitative pricing engine can access market data stored in off-heap memory.

The off-heap storage module is responsible for:

- Allocating and managing native memory using the Java Foreign Function and Memory (FFM) API.
- Storing market observations in a Structure of Arrays (SoA) layout.
- Providing methods to access individual observations and contiguous batches.
- Exposing read-only `MemorySegment` views to other modules.
- Providing a common data-access mechanism for Vector API processing, Monte Carlo simulation, risk calculations, and native integration.

Other modules should access the existing storage instance instead of creating their own copies of the raw market-data storage.

---

## 2. Off-Heap Storage Architecture

The engine uses a centralized off-heap storage architecture.

```text
              Market Data Producer
             (Dummy / Live Feed)
                      |
                      v
             OffHeapFloatStorage
                      |
                      v
              Native Memory
               MemorySegment
                      |
          +-----------+-----------+
          |           |           |
          v           v           v
      Raw Data     Raw Batch   Vector API
       Access       Access     Processing
          |           |           |
          v           v           v
      Risk Module  Monte Carlo  ProcessedData
          |           |           |
          +-----------+-----------+
                      |
                      v
              Quantitative Engine
```

The `OffHeapFloatStorage` class manages the raw market data, while other modules access the data through its public methods.

### 2.1 Memory Layout

Each market observation occupies 32 bytes.

The storage uses a Structure of Arrays (SoA) approach.

| Field | Data type | Memory per observation |
|---|---|---:|
| Timestamp | `long` | 8 bytes |
| Bid price | `float` | 4 bytes |
| Ask price | `float` | 4 bytes |
| Bid quantity | `long` | 8 bytes |
| Ask quantity | `long` | 8 bytes |
| **Total** | | **32 bytes** |

The data is maintained in five separate regions of one allocated `MemorySegment`.

```text
                 Allocated MemorySegment
+------------------------------------------------------+
|                                                      |
|  Timestamps     [T0][T1][T2][T3]...                   |
|                                                      |
|  Bid Prices     [B0][B1][B2][B3]...                   |
|                                                      |
|  Ask Prices     [A0][A1][A2][A3]...                   |
|                                                      |
|  Bid Quantities [Q0][Q1][Q2][Q3]...                  |
|                                                      |
|  Ask Quantities [Q0][Q1][Q2][Q3]...                  |
|                                                      |
+------------------------------------------------------+
```

This layout allows the Vector API to process price arrays efficiently without extracting every complete observation into a Java object.

### 2.2 Memory Allocation

The `OffHeapMemoryAllocation` class is responsible for allocating and releasing native memory.

Example:

```java
try (OffHeapMemoryAllocation allocation =
             new OffHeapMemoryAllocation()) {

    allocation.allocateMemory();

    OffHeapFloatStorage storage =
            new OffHeapFloatStorage(
                    allocation.getAllocatedSegment()
            );

    // Use storage while allocation remains open.
}
```

The allocation owns the memory lifetime. The storage object operates on the allocated segment.

**Important:** Other modules must not close the original allocation. The component responsible for the engine lifecycle must keep it open while consumers are accessing the data.

---

## 3. Accessing Off-Heap Data from Other Modules

Other Java modules can use the existing `OffHeapFloatStorage` instance.

There are three primary access approaches:

1. Individual observation access.
2. Sequence-based access.
3. Batch-based access using `MarketDataBatch`.

### 3.1 Individual Observation Access – `read()`

Method:

```java
StoredMarketData read(long logicalIndex);
```

Purpose:

Retrieves one observation using its logical index within the currently retained data.

Example:

```java
StoredMarketData data = storage.read(100);

float bid = data.bid();
float ask = data.ask();

long timestamp = data.timestamp();
long bidQuantity = data.bidQty();
long askQuantity = data.askQty();
```

Use cases:

- Inspecting individual market observations.
- Debugging and validation.
- Reading selected observations for calculations.
- Accessing data without working directly with `MemorySegment`.

The logical index is relative to the currently retained observations. It is not necessarily the same as the absolute sequence number after circular reuse begins.

### 3.2 Sequence-Based Access – `readBySequence()`

Method:

```java
Optional<StoredMarketData> readBySequence(long sequence);
```

Purpose:

Retrieves an observation using its absolute sequence number.

Example:

```java
Optional<StoredMarketData> result =
        storage.readBySequence(5000);

if (result.isPresent()) {

    StoredMarketData data = result.get();

    float bid = data.bid();
    float ask = data.ask();

    // Perform module-specific calculations.
}
```

Use cases:

- Retrieving a particular market observation.
- Accessing observations by their original sequence.
- Tracking market-data progression.
- Retrieving specific observations for risk analysis.

The method returns an `Optional` because a sequence may not be available or may have been overwritten.

### 3.3 Timestamp-Based Access – `findByTimestamp()`

Method:

```java
Optional<StoredMarketData> findByTimestamp(long timestamp);
```

Purpose:

Searches the retained observations using their timestamps.

Example:

```java
Optional<StoredMarketData> result =
        storage.findByTimestamp(timestamp);

result.ifPresent(data -> {

    float bid = data.bid();
    float ask = data.ask();

    // Process the retrieved observation.
});
```

Use cases:

- Finding market data for a particular timestamp.
- Time-based financial analysis.
- Retrieving observations associated with an event.

---

## 4. Batch-Based Access – `readContiguousBatch()`

For high-performance calculations, modules should prefer batch access rather than retrieving observations individually.

Method:

```java
Optional<MarketDataBatch> readContiguousBatch(
        long firstSequence,
        long requestedCount
);
```

Purpose:

Retrieves a contiguous range of observations from off-heap memory.

The method returns a `MarketDataBatch`, which contains read-only `MemorySegment` views of the requested market-data regions.

Example:

```java
Optional<MarketDataBatch> optionalBatch =
        storage.readContiguousBatch(0, 1000);

if (optionalBatch.isPresent()) {

    MarketDataBatch batch = optionalBatch.get();

    System.out.println(
            "First sequence: " + batch.firstSequence()
    );

    System.out.println(
            "Elements: " + batch.elementCount()
    );
}
```

### 4.1 MarketDataBatch Structure

The `MarketDataBatch` record exposes:

```java
public record MarketDataBatch(
        long firstSequence,
        long elementCount,
        MemorySegment timestamps,
        MemorySegment bidPrices,
        MemorySegment askPrices,
        MemorySegment bidQuantities,
        MemorySegment askQuantities
)
```

It provides access to all five data regions without requiring the consumer to access the original storage allocator.

### 4.2 Accessing Batch Values

The following methods can be used to retrieve individual values from a batch.

| Method | Description |
|---|---|
| `firstSequence()` | First absolute sequence in the batch |
| `elementCount()` | Number of observations in the batch |
| `timestampAt(index)` | Timestamp at the specified index |
| `bidAt(index)` | Bid price at the specified index |
| `askAt(index)` | Ask price at the specified index |
| `bidQtyAt(index)` | Bid quantity at the specified index |
| `askQtyAt(index)` | Ask quantity at the specified index |

Example:

```java
MarketDataBatch batch =
        storage.readContiguousBatch(0, 100)
                .orElseThrow();

for (long i = 0; i < batch.elementCount(); i++) {

    float bid = batch.bidAt(i);
    float ask = batch.askAt(i);

    long timestamp = batch.timestampAt(i);

    // Perform calculations.
}
```

### 4.3 Direct MemorySegment Access

Modules requiring direct access to primitive data can use the segment accessors.

```java
MemorySegment bids = batch.bidPrices();

MemorySegment asks = batch.askPrices();

MemorySegment timestamps = batch.timestamps();
```

These views are read-only.

For example, the Vector API can consume the bid and ask segments directly without first copying them into ordinary Java arrays.

**Important:** A `MarketDataBatch` is a view of the original storage, not an independent snapshot. Its data can change if the circular storage overwrites the corresponding physical slots.

### 4.4 Contiguous Batch Limitation

The storage uses circular reuse after reaching its capacity.

Therefore, one physical batch cannot necessarily cross the circular-buffer wraparound boundary.

A module requesting a large sequence range must check the returned `elementCount()` and retrieve subsequent contiguous batches when necessary.

Never assume that the returned batch always contains the full requested count.

---

## 5. Storage Information and Sequence Tracking

Other modules can use storage metadata to understand which observations are currently available.

| Method | Purpose |
|---|---|
| `getTotalWritten()` | Total observations written since initialization |
| `getStoredCount()` | Number of currently retained observations |
| `getCapacity()` | Maximum physical observation capacity |
| `getOldestSequence()` | Oldest retained absolute sequence |
| `getNewestSequence()` | Newest retained absolute sequence |

Example:

```java
long oldest = storage.getOldestSequence();

long newest = storage.getNewestSequence();

long retained = storage.getStoredCount();

System.out.println("Oldest: " + oldest);
System.out.println("Newest: " + newest);
System.out.println("Retained: " + retained);
```

These methods help consumers determine which sequence ranges are currently available before requesting data.

The storage also exposes operational information through methods such as:

```java
storage.getAllocatedBytes();

storage.getMemoryUtilization();

storage.getRemainingCapacity();

storage.getStorageState();
```

These can be used by monitoring and benchmarking components.

---

## 6. Accessing Vector API Processing

The Vector API module provides an additional processing layer over the raw off-heap market data.

Instead of every module implementing its own SIMD calculations, consumers can use `VectorDataService`.

### 6.1 VectorDataService

Constructor:

```java
VectorDataService(
        OffHeapFloatStorage storage,
        Arena outputArena
);
```

The service uses the existing storage instance and a separate arena for calculated output.

Main method:

```java
ProcessedData processBatch(
        long firstSequence,
        long batchSize
);
```

Purpose:

1. Retrieves the requested raw market-data batch.
2. Passes the batch to `VectorProcessor`.
3. Calculates mid-prices and spreads.
4. Returns the results through `ProcessedData`.

Example:

```java
VectorDataService vectorService =
        new VectorDataService(storage, outputArena);

ProcessedData result =
        vectorService.processBatch(0, 1000);
```

### 6.2 Vector Processing Calculations

The current Vector API implementation calculates two metrics.

**Mid-price:**

\[
MidPrice = \frac{Bid + Ask}{2}
\]

**Spread:**

\[
Spread = Ask - Bid
\]

The implementation uses `FloatVector` and `VectorSpecies` to process multiple floating-point values in a vector operation.

Remaining elements that do not fill a complete vector are handled through scalar processing.

### 6.3 ProcessedData

The result is returned using:

```java
public record ProcessedData(
        long firstSequence,
        long elementCount,
        MemorySegment midPrices,
        MemorySegment spreads
)
```

Available access methods:

| Method | Description |
|---|---|
| `firstSequence()` | First sequence represented by the result |
| `elementCount()` | Number of processed observations |
| `midPrices()` | Read-only mid-price memory segment |
| `spreads()` | Read-only spread memory segment |
| `midPriceAt(index)` | Retrieves one calculated mid-price |
| `spreadAt(index)` | Retrieves one calculated spread |

Example:

```java
ProcessedData result =
        vectorService.processBatch(0, 1000);

for (long i = 0; i < result.elementCount(); i++) {

    float midPrice = result.midPriceAt(i);

    float spread = result.spreadAt(i);

    // Pass calculated values to another module.
}
```

### 6.4 Processing an Existing MarketDataBatch

If a module has already retrieved a batch, it can use the service's batch-processing method instead of requesting the data again.

```java
MarketDataBatch batch =
        storage.readContiguousBatch(0, 1000)
                .orElseThrow();

ProcessedData result =
        vectorService.process(batch);
```

This avoids retrieving the same batch twice.

---

## 7. Integration Examples for Other Modules

### 7.1 Monte Carlo Module

The Monte Carlo module can consume processed mid-prices and spreads without implementing the Vector API calculations again.

```java
public class MonteCarloModule {

    private final VectorDataService vectorService;

    public MonteCarloModule(
            VectorDataService vectorService
    ) {
        this.vectorService = vectorService;
    }

    public void processMarketData(
            long firstSequence,
            long count
    ) {

        ProcessedData data =
                vectorService.processBatch(
                        firstSequence,
                        count
                );

        for (long i = 0; i < data.elementCount(); i++) {

            float midPrice = data.midPriceAt(i);

            float spread = data.spreadAt(i);

            // Use these values in Monte Carlo calculations.
        }
    }
}
```

### 7.2 Risk Calculation Module

A risk module can retrieve raw market observations directly.

```java
public class RiskModule {

    private final OffHeapFloatStorage storage;

    public RiskModule(OffHeapFloatStorage storage) {
        this.storage = storage;
    }

    public void inspectMarketData(long sequence) {

        storage.readBySequence(sequence)
                .ifPresent(data -> {

                    float bid = data.bid();

                    float ask = data.ask();

                    long timestamp = data.timestamp();

                    // Perform risk-related calculations.
                });
    }
}
```

### 7.3 Other Processing Modules

A module that needs a large set of raw observations should use `readContiguousBatch()`.

A module that only needs a calculated mid-price should use `VectorDataService`.

This keeps raw-data access and calculation responsibilities separate.

---

## 8. Memory Management and Lifetime Rules

Correct memory management is important because the engine uses off-heap native memory.

### 8.1 Original Storage Memory

The `OffHeapMemoryAllocation` instance owns the original market-data memory.

The allocation must remain open while:

- `OffHeapFloatStorage` is being used.
- `MarketDataBatch` views are being accessed.
- Any consumer is reading the underlying market data.

Do not close the original allocation from an individual consumer module.

### 8.2 Vector Output Memory

The `VectorDataService` uses a separate output arena.

Example:

```java
try (Arena outputArena = Arena.ofShared()) {

    VectorDataService vectorService =
            new VectorDataService(storage, outputArena);

    ProcessedData result =
            vectorService.processBatch(0, 1000);

    // Consume results while the arena remains open.
}
```

The output arena must remain open while downstream modules use the `ProcessedData` segments.

The current implementation allocates output memory for each processing request. A long-running engine should eventually introduce bounded output-buffer reuse or an explicit result-lifetime strategy.

### 8.3 Shared Arena and Multithreading

The storage uses a shared arena to support access from multiple threads.

However, a shared arena only allows cross-thread access. It does not automatically provide:

- Thread synchronization.
- Protection against simultaneous writes and reads.
- Protection against circular-buffer overwrites.
- Producer-consumer coordination.

Before enabling continuous concurrent ingestion, the engine must implement sequence publication and consumer coordination or another suitable protection mechanism.

---

## 9. Integration Guidelines

All modules should follow these guidelines.

1. Reuse the existing `OffHeapFloatStorage` instance.
2. Do not allocate another copy of the complete raw market-data dataset.
3. Use `read()` for individual logical-index access.
4. Use `readBySequence()` for absolute sequence-based access.
5. Use `findByTimestamp()` for timestamp-based lookup.
6. Use `readContiguousBatch()` for high-volume raw-data processing.
7. Use `VectorDataService.processBatch()` when calculated mid-prices and spreads are required.
8. Use `VectorDataService.process()` when a `MarketDataBatch` is already available.
9. Use `ProcessedData` to consume Vector API outputs.
10. Check actual returned batch sizes rather than assuming the requested count was retrieved.
11. Never close the original storage allocation from a consumer module.
12. Ensure that memory views are not accessed after their owning arena has closed.
13. Coordinate concurrent access before enabling producer-consumer processing.

---

## 10. Native C/C++ Integration

Java modules can directly access `MemorySegment` objects through the Java FFM API.

Native C/C++ modules cannot directly use Java objects such as:

- `OffHeapFloatStorage`
- `MarketDataBatch`
- `ProcessedData`
- `VectorDataService`

Native integration requires a suitable boundary using the FFM API, such as native function calls and carefully managed native memory addresses.

The native module must receive valid addresses, lengths, layouts, and lifetime guarantees.

It must not assume that a Java object reference is equivalent to a native pointer.

---

## 11. Current Implementation Status

| Component | Responsibility | Status |
|---|---|---|
| `OffHeapMemoryAllocation` | Native memory allocation and lifetime | Implemented |
| `OffHeapFloatStorage` | Raw off-heap storage and access | Implemented |
| `MarketDataBatch` | Read-only batch interface | Implemented |
| `StoredMarketData` | Individual observation representation | Implemented |
| `DummyMarketDataGenerator` | Generates test observations | Implemented |
| `VectorProcessor` | SIMD mid-price and spread calculations | Implemented |
| `VectorDataService` | Connects storage and Vector API processing | Implemented |
| `ProcessedData` | Exposes calculated output | Implemented |
| `FloatStorageSession` | Interactive testing and validation | Integration testing |


The implementation currently supports raw market-data access and Vector API calculations for mid-price and spread.

Additional financial calculations, such as Delta, Gamma, Vega, Theta, and Monte Carlo simulation, can be developed as separate processing modules using the established data-access contracts.

---
## Latest Implementation Update – SPSC Producer-Consumer Coordination

### 1. Introduction

The off-heap storage module has been extended with a Single-Producer Single-Consumer (SPSC) coordination mechanism. The primary objective is to prevent the producer from overwriting market-data observations while the consumer is still accessing or processing them.

### 2. Published and Consumed Sequence Tracking

Two sequence counters have been introduced in `OffHeapFloatStorage`:

- **Published Sequence:** Represents the next sequence number that has not yet been published to the consumer.
- **Consumed Sequence:** Represents the next sequence number that the consumer has not yet finished processing.

The producer updates the published sequence only after successfully writing all five market-data fields into off-heap memory.

The consumer advances the consumed sequence after completing its processing operation.

### 3. VarHandle-Based Synchronization

Java `VarHandle` operations are used to coordinate access to the sequence counters.

- `setRelease()` publishes newly written market data.
- `getAcquire()` ensures that the consumer observes published data.
- `compareAndSet()` supports safe advancement of the consumed sequence.

This establishes the required memory visibility between the producer and consumer threads.

### 4. Circular Buffer Overwrite Protection

Previously, the circular storage mechanism could reuse an existing memory slot after reaching physical capacity.

With the new SPSC mechanism, the producer checks the difference between the published and consumed sequences before inserting another observation.

If the number of unconsumed observations reaches the storage capacity, further insertion is rejected.

This introduces a backpressure mechanism that prevents the producer from overwriting data that has not yet been consumed.

### 5. Consumer Acknowledgement

A new method, `advanceConsumedSequence()`, has been introduced.

It updates the consumer's progress after successful processing.

The method validates that the consumer sequence:
- Does not move backwards.
- Does not advance beyond the published sequence.
- Advances only through available observations.

The producer can reuse previously occupied slots only after the consumer has acknowledged the corresponding observations.

### 6. Read and Batch Access Updates

The existing `readBySequence()` and `readContiguousBatch()` methods have been updated to consider the published and consumed sequence boundaries.

The consumer can access only published observations that remain protected by the consumer gate.

The batch retrieval mechanism continues to return read-only `MemorySegment` views.

These views provide the Vector API processing module with direct access to contiguous off-heap market data without copying the original input observations.

### 7. Vector API Consumer Integration

The Vector API processing workflow has been updated to follow the SPSC consumption mechanism.

The consumer retrieves a batch from off-heap storage and passes it to the Vector API processing service.

The processing module calculates mid-price and spread values using SIMD operations.

After successful processing, the session acknowledges the actual number of observations processed.

The consumed sequence is calculated using the returned `ProcessedData` information rather than the originally requested batch size.

This ensures that partially returned batches are acknowledged correctly.

### 8. FloatStorageSession Updates

The interactive `FloatStorageSession` has been updated to support the new producer-consumer sequence tracking.

The `status` command displays published and consumed sequence information along with the remaining storage capacity.

The `next` command reads the next unconsumed observation and acknowledges it after successful reading and display.

The `vector` command processes a requested batch and advances the consumer sequence only after successful Vector API processing.

The `batch`, `read`, `seq`, and `timestamp` commands remain inspection operations and do not automatically acknowledge observations.

### 9. Current Implementation Status

The current implementation establishes the foundation for safe single-producer, single-consumer access to off-heap market data.

It introduces publication tracking, consumer acknowledgement, memory visibility coordination, and overwrite protection.

The implementation currently follows an SPSC model and does not yet provide support for multiple independent producers or consumers.

The next development stage will focus on validating producer-consumer coordination through multithreaded stress testing before introducing multiple Vector API processing workers.

---

## 12. Conclusion

The off-heap storage module acts as the central market-data provider for the Project Panama quantitative pricing engine.

It provides a common source of raw market data through `OffHeapFloatStorage`, individual observation access, sequence-based retrieval, and contiguous `MarketDataBatch` views.

The Vector API module builds on this foundation by processing the raw data and exposing calculated values through `ProcessedData`.

This separation allows the other modules to reuse the same market data without duplicating the storage implementation or independently implementing the same SIMD calculations.

The architecture provides a foundation for integrating Monte Carlo simulation, risk analysis, native C/C++ processing, and future real-time market-data ingestion.
