
# Off-Heap Memory and Vector Processing Data Access

## 1. Purpose

This document explains how application modules can access market data stored in the off-heap memory engine, how Java Foreign Function & Memory (FFM) API manages that memory, and how to retrieve calculated results from the Vector API processing layer.

The main objective is to explain the available methods for:

- Reading individual market-data observations from off-heap storage.
- Retrieving contiguous batches of observations.
- Accessing bid, ask, timestamp and quantity data through MemorySegment views.
- Calculating metrics such as mid-price and spread using the Java Vector API.
- Retrieving processed results and passing them to other application components for further calculations.

The focus is on the Java interfaces currently implemented in the project. These interfaces allow downstream modules to access data without depending on the internal memory allocation and offset calculations.

---

## 2. Overall Data Flow

```text
Market Data Generator / Producer
              |
              v
       OffHeapFloatStorage
        (FFM MemorySegment)
              |
       Storage Read Methods
              |
              v
         MarketDataBatch
              |
              v
         VectorDataService
              |
              v
          VectorProcessor
            (Vector API)
              |
              v
           ProcessedData
              |
              v
     Other Application Modules
```

### Component Responsibilities

| Component | Responsibility |
|---|---|
| `OffHeapMemoryAllocation` | Allocates and manages off-heap memory using Arena and MemorySegment. |
| `OffHeapFloatStorage` | Stores and provides access to raw market data. |
| `MarketDataBatch` | Provides bounded read-only views of contiguous market-data observations. |
| `VectorDataService` | Retrieves batches and coordinates vector processing. |
| `VectorProcessor` | Performs numerical calculations using the Java Vector API. |
| `ProcessedData` | Exposes calculated results such as mid-prices and spreads. |
| `ProcessedDataConsumer` | Provides an interface for passing processed results to another component. |

---

## 3. Off-Heap Memory and Java FFM API

The project uses the Java Foreign Function & Memory (FFM) API to allocate and access memory outside the Java heap.

The main FFM concepts used are:

| FFM Concept | Purpose |
|---|---|
| `Arena` | Controls the lifetime of off-heap memory allocation. |
| `MemorySegment` | Represents a bounded region of memory and provides access to its contents. |
| `ValueLayout` | Defines the data type used when reading and writing values. |
| `asSlice()` | Creates a bounded view of a particular memory region. |
| `asReadOnly()` | Creates a read-only view of a memory segment. |

### Arena Management

The Arena controls the lifetime of allocated memory.

The storage implementation uses the allocated MemorySegment to organize the market-data fields into separate memory regions.

The Arena must remain open while the storage or any memory views backed by it are being accessed.

`Arena.ofShared()` allows access from multiple Java threads, whereas `Arena.ofConfined()` restricts access to its owning thread.

A shared Arena does not automatically provide synchronization between producers and consumers.

---

## 4. Off-Heap Memory Layout

The storage implementation uses a Structure of Arrays (SoA) approach.

Instead of storing all market-data fields together in individual records, the data is organized into separate contiguous memory regions.

| Data Field | Java Type | Memory per Observation |
|---|---|---:|
| Timestamp | `long` | 8 bytes |
| Bid Price | `float` | 4 bytes |
| Ask Price | `float` | 4 bytes |
| Bid Quantity | `long` | 8 bytes |
| Ask Quantity | `long` | 8 bytes |
| **Total** | | **32 bytes** |

For N observations:

```text
Total Memory = N × 32 bytes
```

### Memory Region Organization

```text
Allocated MemorySegment
|
|-- Timestamp Region
|
|-- Bid Price Region
|
|-- Ask Price Region
|
|-- Bid Quantity Region
|
|-- Ask Quantity Region
```

This structure allows individual fields to be accessed independently.

The contiguous bid and ask price regions are particularly useful for Vector API calculations because multiple float values can be processed together.

---

## 5. Methods for Accessing Raw Off-Heap Data

The `OffHeapFloatStorage` class provides methods to retrieve individual observations and batches of observations.

### 5.1 `read(long logicalIndex)`

Reads an observation using its logical position in the retained storage.

```java
StoredMarketData data = storage.read(logicalIndex);
```

Useful when a particular observation is required by its position.

### 5.2 `readBySequence(long sequence)`

Retrieves an observation using its logical sequence number.

```java
storage.readBySequence(sequence).ifPresent(data -> {

    System.out.println("Sequence: " + data.sequence());
    System.out.println("Timestamp: " + data.timestamp());
    System.out.println("Bid: " + data.bid());
    System.out.println("Ask: " + data.ask());
    System.out.println("Bid Quantity: " + data.bidQty());
    System.out.println("Ask Quantity: " + data.askQty());

});
```

This method returns an `Optional<StoredMarketData>`.

It is useful when another component needs to retrieve a particular observation without directly accessing the underlying MemorySegment.

### 5.3 `findByTimestamp(long timestamp)`

Searches for an observation using its timestamp.

```java
storage.findByTimestamp(timestamp);
```

Useful when locating a particular observation by time.

The current lookup implementation uses linear searching, so it is more suitable for occasional lookups than repeated large-scale queries.

### 5.4 `readContiguousBatch(long firstSequence, long maxElements)`

This is one of the most important methods for downstream processing.

```java
var batchResult =
        storage.readContiguousBatch(firstSequence, 1024);

if (batchResult.isPresent()) {

    MarketDataBatch batch = batchResult.get();

    System.out.println("First Sequence: "
            + batch.firstSequence());

    System.out.println("Elements: "
            + batch.elementCount());

}
```

This method returns an `Optional<MarketDataBatch>`.

It provides a bounded contiguous view of the requested observations without copying all the underlying market data into Java arrays.

It is particularly useful when processing large amounts of data through the Vector API.

### 5.5 Direct Price Memory Views

The storage also exposes read-only views of the price regions:

```java
storage.getBidPricesView();

storage.getAskPricesView();
```

These methods are useful when a component needs direct read access to the underlying price regions.

They should be used with an understanding of the storage's ring-buffer layout and sequence mapping. For chronological processing, prefer `readContiguousBatch()`.

---

## 6. MarketDataBatch: Accessing Batch Data

`MarketDataBatch` provides a structured interface for accessing a contiguous group of observations.

It contains the following metadata:

```java
batch.firstSequence();

batch.elementCount();
```

### Individual Value Accessors

| Method | Description |
|---|---|
| `timestampAt(index)` | Retrieves a timestamp. |
| `bidAt(index)` | Retrieves a bid price. |
| `askAt(index)` | Retrieves an ask price. |
| `bidQtyAt(index)` | Retrieves a bid quantity. |
| `askQtyAt(index)` | Retrieves an ask quantity. |

Example:

```java
for (long i = 0; i < batch.elementCount(); i++) {

    long timestamp = batch.timestampAt(i);

    float bid = batch.bidAt(i);

    float ask = batch.askAt(i);

    long bidQty = batch.bidQtyAt(i);

    long askQty = batch.askQtyAt(i);

}
```

### MemorySegment Accessors

`MarketDataBatch` also provides direct access to its bounded memory views.

```java
batch.timestamps();

batch.bidPrices();

batch.askPrices();

batch.bidQuantities();

batch.askQuantities();
```

These methods return the corresponding MemorySegment views.

The views are read-only and represent the selected batch region of the original off-heap allocation.

They are useful for passing contiguous data to processing methods without individually retrieving every value through Java accessor methods.

---

## 7. Sequence Numbers and Ring Buffer Access

The storage uses a ring-buffer mechanism.

When the allocated capacity is reached, new observations reuse existing physical positions and overwrite older retained observations.

Logical sequence numbers continue increasing even when physical positions are reused.

Important points:

- A sequence number can be read while its observation is retained.
- Overwritten observations are no longer available.
- Future sequence numbers cannot be retrieved before insertion.
- A contiguous batch cannot cross a physical ring-buffer boundary.

If the requested data spans a ring-buffer boundary, multiple batch reads may be required.

The next sequence can be calculated using:

```java
long nextSequence =
        batch.firstSequence() + batch.elementCount();
```

This allows a consumer to continue reading subsequent batches.

---

## 8. Java Vector API Processing Layer

The Vector API processing layer reads a `MarketDataBatch` and performs numerical calculations on the bid and ask price regions.

The processing architecture separates the responsibilities of data retrieval and numerical calculations.

### 8.1 VectorDataService

`VectorDataService` acts as the main access point for processing raw market data.

Its main method is:

```java
ProcessedData processed =
        vectorDataService.processBatch(firstSequence, batchSize);
```

Parameters:

- `firstSequence`: Starting logical sequence number.
- `batchSize`: Maximum number of observations requested for processing.

The service:

1. Retrieves a contiguous batch from `OffHeapFloatStorage`.
2. Allocates output memory for the actual batch size.
3. Invokes the VectorProcessor.
4. Returns a ProcessedData object containing the calculated results.

This allows another application component to request processed data without directly managing Vector API operations or output memory allocation.

### 8.2 VectorProcessor

`VectorProcessor` performs numerical calculations using the Java Vector API.

The current calculations include:

**Mid-Price Calculation**

```text
Mid Price = (Bid Price + Ask Price) / 2
```

**Spread Calculation**

```text
Spread = Ask Price - Bid Price
```

The processor reads bid and ask values from the batch's MemorySegment views and stores calculated results in separate output memory regions.

It uses vector operations to process multiple float values together, with scalar processing for any remaining elements that do not fill a complete vector.

The original market-data memory is not modified during these calculations.

---

## 9. Accessing Vector API Results through ProcessedData

`ProcessedData` provides the interface for retrieving the calculated metrics.

It currently contains:

| Component / Method | Description |
|---|---|
| `firstSequence()` | First sequence number of the processed batch. |
| `elementCount()` | Number of processed observations. |
| `midPrices()` | Read-only MemorySegment containing calculated mid-prices. |
| `spreads()` | Read-only MemorySegment containing calculated spreads. |
| `midPriceAt(index)` | Retrieves an individual calculated mid-price. |
| `spreadAt(index)` | Retrieves an individual calculated spread. |

### 9.1 Accessing Individual Results

```java
ProcessedData processed =
        vectorDataService.processBatch(0, 1024);

float midPrice = processed.midPriceAt(0);

float spread = processed.spreadAt(0);
```

The index is relative to the processed batch, not the global sequence number.

### 9.2 Iterating through Processed Results

```java
for (long i = 0; i < processed.elementCount(); i++) {

    float midPrice = processed.midPriceAt(i);

    float spread = processed.spreadAt(i);

    // Use these calculated values for further processing.
}
```

This is useful when another module needs to consume the calculated metrics individually.

### 9.3 Accessing Result Memory Directly

For components that can work directly with contiguous memory:

```java
MemorySegment midPriceMemory =
        processed.midPrices();

MemorySegment spreadMemory =
        processed.spreads();

long count = processed.elementCount();
```

These methods provide read-only MemorySegment views containing the calculated results.

The output Arena must remain open while these views are being accessed.

---

## 10. Passing Results to Other Application Components

The processing architecture is designed to allow other modules to consume calculated values without depending on the internal implementation of the Vector API processor.

The `ProcessedDataConsumer` interface provides a simple integration contract.

```java
public interface ProcessedDataConsumer {

    void consume(ProcessedData data);

}
```

A downstream component can implement this interface and access the calculated values.

Example:

```java
public class ExampleMetricsConsumer
        implements ProcessedDataConsumer {

    @Override
    public void consume(ProcessedData data) {

        for (long i = 0; i < data.elementCount(); i++) {

            float midPrice = data.midPriceAt(i);

            float spread = data.spreadAt(i);

            // Perform further calculations here.
        }
    }
}
```

The receiving component can use these values for further numerical processing, statistical analysis, simulation inputs, pricing or other domain-specific calculations.

The interface does not prescribe which downstream algorithm must consume the data.

### Connecting the Service and Consumer

```java
ProcessedData processed =
        vectorDataService.processBatch(0, 1024);

ProcessedDataConsumer consumer =
        new ExampleMetricsConsumer();

consumer.consume(processed);
```

This approach keeps the processing layer independent and allows additional modules to use the same processed-data interface.

---

## 11. Extending the Processing Layer

The current implementation exposes mid-prices and spreads.

The same architecture can be extended to calculate additional metrics.

Possible extensions include:

- Price returns.
- Minimum and maximum prices.
- Average prices.
- Volatility-related metrics.
- Other numerical calculations required by downstream modules.

The recommended implementation flow is:

1. Retrieve the required raw values using `MarketDataBatch`.
2. Implement the numerical calculation in `VectorProcessor`.
3. Store the calculated values in separate output memory.
4. Expose the results through `ProcessedData` or another appropriate result type.
5. Allow downstream components to retrieve and consume the calculated metrics.

New result accessors should only be introduced when the corresponding calculation and output storage have actually been implemented.

---

## 12. Memory Lifetime and Safe Access

MemorySegment views are not independent copies of the original data.

### Raw Input Memory

- The storage Arena must remain open while input data is being accessed.
- A batch view does not reserve its ring-buffer positions.
- A producer can overwrite a physical slot after the storage reaches capacity.
- Appropriate producer-consumer coordination will be needed before concurrent processing is introduced.

### Processed Output Memory

- The output Arena must remain open while consumers access ProcessedData.
- Processed results are stored separately from the original market-data regions.
- Closing the output Arena invalidates its associated result views.

### Thread Safety

`Arena.ofShared()` allows cross-thread memory access, but does not automatically make the ring-buffer implementation thread-safe.

A future concurrent producer-consumer pipeline should coordinate reads and writes using sequence tracking, slot ownership, locks or another suitable synchronization mechanism.

---

## 13. Possible Native C/C++ Integration

The Java FFM API also provides the ability to access native functions and pass memory segments to native code.

For a future native integration, the following batch accessors could be relevant:

```java
batch.bidPrices();

batch.askPrices();

batch.timestamps();

batch.bidQuantities();

batch.askQuantities();

batch.elementCount();
```

A Java FFM bridge can use:

- `Linker`
- `SymbolLookup`
- `FunctionDescriptor`
- Downcall `MethodHandle`

These APIs can be used to invoke native functions with compatible signatures.

The native code must respect the lifetime and ownership of Java-managed memory. It must not free the memory or retain its address beyond the permitted lifetime.

This is a possible future extension. The current Java Vector API processing path is separate from native C/C++ execution.

---

## 14. Current Implementation Status

| Component / Feature | Status |
|---|---|
| FFM-based off-heap allocation | Implemented |
| Arena-based memory lifecycle | Implemented |
| SoA storage layout | Implemented |
| Timestamp, bid, ask and quantity storage | Implemented |
| Sequence-based data access | Implemented |
| Timestamp-based lookup | Implemented |
| Contiguous batch access | Implemented |
| Read-only MemorySegment batch views | Implemented |
| Java Vector API processing layer | Implemented in current design |
| Mid-price calculation | Implemented in current design |
| Spread calculation | Implemented in current design |
| ProcessedData result interface | Implemented |
| VectorDataService access interface | Implemented |
| ProcessedDataConsumer interface | Defined |
| Native C/C++ integration | Future extension |
| Coordinated concurrent producer-consumer access | Future work |
| Additional numerical metrics | Future extension |

---

## 15. Quick Method Reference

### Raw Off-Heap Storage

```java
storage.read(logicalIndex);

storage.readBySequence(sequence);

storage.findByTimestamp(timestamp);

storage.readContiguousBatch(firstSequence, maxElements);

storage.getBidPricesView();

storage.getAskPricesView();
```

### MarketDataBatch Access

```java
batch.firstSequence();

batch.elementCount();

batch.timestampAt(index);

batch.bidAt(index);

batch.askAt(index);

batch.bidQtyAt(index);

batch.askQtyAt(index);
```

### Direct Batch Memory Access

```java
batch.timestamps();

batch.bidPrices();

batch.askPrices();

batch.bidQuantities();

batch.askQuantities();
```

### Vector API Processing

```java
ProcessedData processed =
        vectorDataService.processBatch(firstSequence, batchSize);
```

### Processed Result Access

```java
processed.firstSequence();

processed.elementCount();

processed.midPriceAt(index);

processed.spreadAt(index);

processed.midPrices();

processed.spreads();
```

### Downstream Integration

```java
consumer.consume(processed);
```

These methods provide the main access path from raw off-heap market data to calculated metrics and onward to other application components.

---

## References

- [Java 25 MemorySegment API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/MemorySegment.html)
- [Java 25 Arena API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html)
- [Java 25 Vector API](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.incubator.vector/jdk/incubator/vector/package-summary.html)
- [Java 25 FFM API Guide](https://docs.oracle.com/en/java/javase/25/core/memory-segments-and-arenas.html)
