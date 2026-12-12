# Implementation Details – Off-Heap Memory Management

This document explains the internal implementation of off-heap memory management in the Quantitative Pricing Engine.

It covers the current implementation using Java 25's Foreign Function & Memory API, including memory allocation, tick storage, data retrieval, validation and memory lifecycle management.

---

## 1. Overview of the Implementation

The current implementation uses Java's Foreign Function & Memory API to allocate and manage native memory outside the Java heap.

Market tick records are stored directly inside a `MemorySegment`.

Instead of creating a separate Java object for every stored tick, the application uses a fixed-size binary record layout and calculates byte offsets to access individual fields.

### Current Implementation Configuration

| Parameter | Configuration |
|---|---|
| Java Version | Java 25 |
| Memory API | Foreign Function & Memory API |
| Allocated Memory | 256 MB |
| Arena Type | `Arena.ofConfined()` |
| Alignment | 64 bytes |
| Tick Record Size | 40 bytes |
| Current Test Records | 10 |
| Data Storage | Off-heap `MemorySegment` |

### Overall Data Flow

```text
          PricingEngine
                |
                | 1. Allocate Memory
                v
       OffHeapTickStorage
                |
                v
     OffHeapMemoryAllocation
                |
                v
              Arena
                |
                v
          MemorySegment
                |
                | 2. Insert Market Ticks
                v
          MemorySegment
                |
                | 3. Retrieve Market Ticks
                v
          MemorySegment
                |
                | 4. Display Retrieved Data
                v
         Console Tick Viewer
```

---

## 2. Class Responsibilities

The implementation is separated into four main classes and interfaces.

### 2.1 OffHeapMemoryAllocation

**Responsibility:** Manages native memory allocation, access and deallocation.

This class acts as the base memory-management component.

It contains the following important fields:

```java
protected static final long OFF_HEAP_MEMORY_BYTES =
        256L * 1024L * 1024L;

protected static final long CACHE_LINE_ALIGNMENT = 64L;

protected Arena arena;
protected MemorySegment offHeapBlock;
```

#### Memory Size Calculation

The memory allocation is calculated as:

```java
256L * 1024L * 1024L
```

Since:

- 1 KB = 1024 bytes
- 1 MB = 1024 × 1024 bytes

Therefore:

```text
256 × 1024 × 1024 = 268,435,456 bytes
```

The application allocates 256 MB of native memory.

#### Arena Creation

```java
Arena newArena = Arena.ofConfined();
```

An Arena controls the lifecycle of the native memory allocation.

`Arena.ofConfined()` creates an Arena that can only be accessed from the thread that owns it.

This is suitable for the current single-threaded implementation.

In a future concurrent implementation, we will evaluate shared Arena usage and the synchronization required to safely access shared memory.

#### Memory Allocation

```java
MemorySegment newBlock = newArena.allocate(
        OFF_HEAP_MEMORY_BYTES,
        CACHE_LINE_ALIGNMENT
);
```

The `allocate()` method creates a native memory segment with the requested size and alignment.

The returned `MemorySegment` represents the allocated native memory region.

The application maintains references to both:

- `arena` – manages the memory lifecycle.
- `offHeapBlock` – represents the allocated memory region.

#### Memory Access

The `getMemorySegment()` method provides controlled access to the allocated memory.

Before returning the segment, it checks:

1. Whether the allocator has been closed.
2. Whether an Arena exists.
3. Whether a MemorySegment exists.
4. Whether the Arena's memory scope is still alive.

This prevents operations from accessing memory that has not been allocated or has already been released.

#### Memory Deallocation

The class implements:

```java
public class OffHeapMemoryAllocation
        implements AutoCloseable
```

The `close()` method closes the Arena.

Closing the Arena releases the native memory associated with it.

The method also clears the stored references to the Arena and MemorySegment.

---

## 3. Market Tick Memory Layout

Each market tick is represented using a fixed-size record of 40 bytes.

The record contains five fields.

| Field | Data Type | Offset | Size |
|---|---|---:|---:|
| Timestamp | `long` | 0 | 8 bytes |
| Bid Price | `double` | 8 | 8 bytes |
| Ask Price | `double` | 16 | 8 bytes |
| Bid Quantity | `long` | 24 | 8 bytes |
| Ask Quantity | `long` | 32 | 8 bytes |
| **Total** | | | **40 bytes** |

### Why Use a Fixed-Size Record?

Every tick has the same memory structure.

Therefore, the application can calculate the starting address of any tick without searching through Java objects.

The offset calculation is:

```java
long offset = index * TICK_SIZE;
```

Where:

- `index` identifies the tick.
- `TICK_SIZE` is 40 bytes.

### Example: Memory Positions of 10 Ticks

| Tick Index | Starting Offset | Ending Byte |
|---:|---:|---:|
| 0 | 0 | 39 |
| 1 | 40 | 79 |
| 2 | 80 | 119 |
| 3 | 120 | 159 |
| 4 | 160 | 199 |
| 5 | 200 | 239 |
| 6 | 240 | 279 |
| 7 | 280 | 319 |
| 8 | 320 | 359 |
| 9 | 360 | 399 |

The total memory occupied by 10 tick records is:

```text
10 × 40 = 400 bytes
```

Although 256 MB is allocated, only 400 bytes are occupied by these 10 records.

The remaining allocated capacity is available for future tick insertion.

---

## 4. OffHeapTickStorage

**Responsibility:** Implements market tick insertion, retrieval and display operations.

This class extends `OffHeapMemoryAllocation` and implements the `TickStorage` interface.

```java
public class OffHeapTickStorage
        extends OffHeapMemoryAllocation
        implements TickStorage
```

It inherits the memory allocation and lifecycle management functionality from its parent class.

### Important Fields

```java
private static final long TICK_SIZE = 40;

private static final long MAX_TICKS = 1_000_000;

private long tickCount = 0;
```

- `TICK_SIZE` defines the number of bytes occupied by one tick.
- `MAX_TICKS` defines the configured maximum number of stored records.
- `tickCount` tracks how many complete records have been inserted.

The effective record capacity is limited by both the configured maximum tick count and the allocated segment size.

---

## 5. Market Tick Insertion

The `insertTick()` method writes market tick data directly into off-heap memory.

Its parameters are:

```java
insertTick(
        long timestamp,
        double bid,
        double ask,
        long bidQty,
        long askQty
);
```

### Step 1: Validate Market Data

Before inserting a tick, the application validates the incoming values.

The current validation rules are:

- Bid and ask prices must be finite.
- Bid and ask prices must be positive.
- Ask price must not be lower than bid price.
- Quantities cannot be negative.

Invalid market data is rejected using `InvalidMarketDataException`.

### Step 2: Obtain the MemorySegment

```java
MemorySegment memory = getMemorySegment();
```

The application obtains the allocated native memory segment through the parent allocator.

### Step 3: Calculate the Offset

```java
offset = Math.multiplyExact(tickCount, TICK_SIZE);
```

For the first tick:

```text
offset = 0 × 40 = 0
```

For the second tick:

```text
offset = 1 × 40 = 40
```

`Math.multiplyExact()` detects integer overflow instead of silently producing an incorrect offset.

### Step 4: Check Available Capacity

```java
if (offset > memory.byteSize() - TICK_SIZE) {
    throw new BufferFullException(
            "Off-heap tick buffer is full."
    );
}
```

This ensures that an entire 40-byte record fits inside the allocated segment.

### Step 5: Write the Record

The following statements write the individual fields into native memory:

```java
memory.set(ValueLayout.JAVA_LONG, offset, timestamp);

memory.set(ValueLayout.JAVA_DOUBLE, offset + 8, bid);

memory.set(ValueLayout.JAVA_DOUBLE, offset + 16, ask);

memory.set(ValueLayout.JAVA_LONG, offset + 24, bidQty);

memory.set(ValueLayout.JAVA_LONG, offset + 32, askQty);
```

Each statement writes a value at its corresponding byte offset.

### Step 6: Update the Tick Counter

```java
tickCount++;
```

The counter is updated only after all five fields have been written successfully.

This prevents an incomplete record from being counted as a successfully inserted tick.

---

## 6. Market Tick Retrieval

The `readTick()` method retrieves an individual tick from off-heap memory.

The method accepts a tick index.

```java
readTick(long index);
```

### Step 1: Validate the Tick Index

```java
if (index < 0 || index >= tickCount) {
    throw new IndexOutOfBoundsException(
            "Invalid tick index: " + index
    );
}
```

The application does not allow access to negative indexes or records that have not been inserted.

### Step 2: Calculate the Record Offset

```java
long offset = Math.multiplyExact(index, TICK_SIZE);
```

The starting position is calculated using the tick index and record size.

### Step 3: Read Values From MemorySegment

```java
long timestamp = memory.get(
        ValueLayout.JAVA_LONG, offset
);

double bid = memory.get(
        ValueLayout.JAVA_DOUBLE, offset + 8
);

double ask = memory.get(
        ValueLayout.JAVA_DOUBLE, offset + 16
);

long bidQty = memory.get(
        ValueLayout.JAVA_LONG, offset + 24
);

long askQty = memory.get(
        ValueLayout.JAVA_LONG, offset + 32
);
```

The `MemorySegment.get()` operation retrieves values from their corresponding memory positions.

The application then displays the retrieved values.

### Why This Matters

The application does not display the original Java input values.

Instead, the process is:

```text
Manual Tick Input
       |
       v
MemorySegment.set()
       |
       v
Native Memory
       |
       v
MemorySegment.get()
       |
       v
Retrieved Tick Values
```

This demonstrates that the market tick data is successfully stored and retrieved from off-heap memory.

---

## 7. Displaying All Stored Ticks

The `displayAllTicks()` method retrieves and displays every successfully inserted tick.

It performs the following operations:

1. Obtains the MemorySegment.
2. Iterates from index 0 to `tickCount - 1`.
3. Calculates the offset for each record.
4. Retrieves all five fields using `MemorySegment.get()`.
5. Displays the values in a formatted console table.

The method uses `System.out.printf()` to align the displayed columns.

For example:

```java
System.out.printf(
        "%-5d %-16d %-12.2f %-12.2f %-12d %-12d%n",
        index,
        timestamp,
        bid,
        ask,
        bidQty,
        askQty
);
```

`Locale.US` can be supplied to `printf()` to keep decimal formatting consistent regardless of the machine's regional settings.

The output is generated using data retrieved from native memory.

---

## 8. TickStorage Interface

The `TickStorage` interface defines the operations that a tick storage implementation must provide.

```java
public interface TickStorage extends AutoCloseable {

    void allocateMemory();

    void insertTick(
            long timestamp,
            double bid,
            double ask,
            long bidQty,
            long askQty
    );

    void readTick(long index);

    void displayAllTicks();

    long getTickCount();

    @Override
    void close();
}
```

### Why Use an Interface?

The interface separates the operations expected by the pricing engine from the actual storage implementation.

`PricingEngine` depends on the `TickStorage` interface instead of directly depending on the implementation class.

This makes it easier to introduce alternative storage implementations in the future without changing the main execution logic.

---

## 9. PricingEngine

**Responsibility:** Coordinates the execution of the application.

The `PricingEngine` class is the application's main entry point.

It:

1. Creates the tick storage implementation.
2. Allocates native memory.
3. Supplies manually defined market ticks.
4. Displays the number of inserted ticks.
5. Calls `displayAllTicks()` to retrieve and display the stored records.
6. Handles application-level exceptions.

The storage is declared using try-with-resources:

```java
try (TickStorage storage = new OffHeapTickStorage()) {

    storage.allocateMemory();

    // Insert manually defined market ticks.

    storage.displayAllTicks();

}
```

Since the storage implements `AutoCloseable`, Java automatically calls `close()` when execution exits the try-with-resources block.

This ensures that native memory is released even if an exception occurs during the operation.

---

## 10. Exception Handling

The current implementation uses validation and exception handling to protect memory operations.

| Exception | Purpose |
|---|---|
| `MemoryNotAllocatedException` | Indicates that memory is unavailable or has been released |
| `MemoryAllocationException` | Represents a memory allocation failure |
| `BufferFullException` | Indicates that the configured storage capacity has been reached |
| `InvalidMarketDataException` | Indicates invalid bid, ask or quantity values |
| `IndexOutOfBoundsException` | Indicates an invalid tick index |
| `IllegalStateException` | Represents an unexpected failure during a storage operation |

### Why Validate Before Writing?

Invalid data should not be stored in the native memory segment.

For example:

- A negative bid price is invalid.
- A non-finite ask price is invalid.
- A negative bid quantity is invalid.
- An ask price lower than the bid price is rejected.

Validating incoming data before writing protects the integrity of the stored tick records.

---

## 11. Memory Lifecycle

The current implementation uses a confined Arena.

The lifecycle is:

```text
       Application Starts
              |
              v
       Create Tick Storage
              |
              v
        Create Arena
              |
              v
      Allocate 256 MB Memory
              |
              v
       Insert Market Ticks
              |
              v
       Retrieve Market Ticks
              |
              v
        Display Tick Data
              |
              v
        Close the Arena
              |
              v
       Release Native Memory
```

The memory remains allocated during the application's execution.

It is not allocated separately for every tick.

When the application exits the try-with-resources block, the Arena is closed and its allocated native memory is released.

### Current Memory Management Approach

The current implementation uses a single fixed-size segment.

Dynamic allocation, memory reclamation and reuse strategies have not yet been implemented.

These will be evaluated in later development stages when the application starts handling larger tick volumes.

---

## 12. Current Testing Scenario

The current implementation uses 10 manually defined market ticks.

The test verifies:

- Successful allocation of 256 MB native memory.
- Successful insertion of all 10 tick records.
- Correct calculation of record offsets.
- Successful retrieval using `MemorySegment.get()`.
- Correct display of all stored tick values.
- Automatic memory release when the application closes.

The manually supplied data helps isolate storage and retrieval behaviour before integrating a real market data feed.

---

## 13. Future Implementation

The next development stages are:

| Stage | Implementation | Objective |
|---|---|---|
| 1 | Manual tick insertion | Store 10 market ticks in native memory |
| 2 | Tick retrieval | Read records directly from MemorySegment |
| 3 | Console tick viewer | Display retrieved records |
| 4 | Data validation | Verify values, offsets and record boundaries |
| 5 | Basic calculations | Calculate spread, mid-price and quantities |
| 6 | Risk metrics | Introduce basic risk calculations, Delta and Gamma |
| 7 | Variable tick volumes | Test different market data batch sizes |
| 8 | Dynamic memory | Implement chunk allocation and reclamation |
| 9 | Concurrency | Support concurrent ingestion and calculation |
| 10 | Live market data | Integrate actual market data feeds |

### Future Design Considerations

As the project evolves, the following areas will require further investigation:

- Selecting appropriate native memory allocation and reclamation strategies.
- Managing memory usage as market tick volumes increase.
- Preventing race conditions during concurrent data access.
- Protecting memory from being released while calculations are using it.
- Efficiently publishing stored market data to calculation components.
- Integrating native libraries through the Foreign Function & Memory API.

These are future design considerations and are not part of the current implementation.

---

## 14. Implementation Status

**Completed:**

- 256 MB off-heap memory allocation.
- Fixed-size 40-byte market tick records.
- Manual insertion of 10 tick records.
- Direct retrieval from `MemorySegment`.
- Formatted console display of retrieved records.
- Basic market data validation.
- Arena-based memory lifecycle management.

**In Progress:**

- Validation of retrieved data, byte offsets and record boundaries.

**Not Yet Implemented:**

- Financial calculations and risk metrics.
- Dynamic memory management.
- Concurrent market data ingestion.
- Live market data integration.
- Native library interoperability.

---

**Document Purpose:** Technical documentation of the current off-heap memory implementation and its development direction.