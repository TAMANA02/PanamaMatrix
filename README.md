# Quantitative Pricing Engine

A Java-based quantitative pricing engine focused on efficient market tick storage and retrieval using **Java Project Panama's Foreign Function & Memory (FFM) API**.

The project explores off-heap memory management using `Arena` and `MemorySegment` to store structured market data outside the Java heap. The objective is to build a reliable memory-management foundation for future financial calculations, including risk analysis and option pricing.

---

## 1. Project Overview

Financial systems process market data such as bid prices, ask prices, quantities and timestamps. Efficient storage and retrieval of this data are important for building high-performance pricing and risk calculation systems.

Java applications traditionally store objects in heap memory, which is managed by the JVM garbage collector.

This project explores an alternative approach by storing market tick records directly in native memory using Java's Foreign Function & Memory API.

The current implementation focuses on:

- Allocating native memory using Java's FFM API.
- Storing manually defined market ticks in off-heap memory.
- Retrieving stored records directly through `MemorySegment`.
- Displaying retrieved market data in a structured console table.
- Validating incoming market data before storage.
- Managing the lifecycle of allocated native memory.

## 2. Technology Stack

| Technology | Purpose |
|---|---|
| Java 25 | Core programming language |
| Project Panama (FFM API) | Off-heap memory management |
| Arena | Native memory lifecycle management |
| MemorySegment | Accessing and manipulating off-heap memory |
| Maven | Project and dependency management |
| IntelliJ IDEA | Development environment |

## 3. Current Implementation

### 3.1 Off-Heap Memory Allocation

The application allocates **256 MB of native memory** using Java's `Arena` API.

The current configuration uses:

- Memory allocation: 256 MB
- Memory alignment: 64 bytes
- Arena type: `Arena.ofConfined()`
- Memory representation: `MemorySegment`

The allocated memory is retained throughout the execution of the pricing engine and released when the storage resource is closed.

### 3.2 Market Tick Structure

Each market tick is represented as a fixed-size record of **40 bytes**.

| Field | Java Data Type | Offset | Size |
|---|---|---:|---:|
| Timestamp | `long` | 0 | 8 bytes |
| Bid Price | `double` | 8 | 8 bytes |
| Ask Price | `double` | 16 | 8 bytes |
| Bid Quantity | `long` | 24 | 8 bytes |
| Ask Quantity | `long` | 32 | 8 bytes |
| **Total** | | | **40 bytes** |

The application uses byte offsets to locate and access individual fields within each tick record.

### 3.3 Storing Market Ticks

The `OffHeapTickStorage` class implements the insertion logic.

Market data is validated before being written into native memory.

The insertion process uses `MemorySegment.set()` with the corresponding memory layouts and offsets.

The current test scenario inserts 10 manually defined market ticks.

Total memory occupied by these records:

```text
10 ticks × 40 bytes = 400 bytes
```

### 3.4 Retrieving Market Ticks

Stored records are retrieved directly from `MemorySegment` using `MemorySegment.get()`.

The application provides two operations:

- `readTick(index)` – retrieves and displays an individual tick.
- `displayAllTicks()` – retrieves all inserted ticks and displays them in a formatted console table.

The displayed values are read back from off-heap memory rather than reused from the original Java input values.

### 3.5 Market Data Validation

The current implementation validates incoming market data before storage.

The following conditions are checked:

- Bid and ask prices must be finite numbers.
- Bid and ask prices must be positive.
- Ask price must not be lower than bid price.
- Bid and ask quantities cannot be negative.
- Tick insertion must not exceed the configured storage capacity.
- Invalid tick indexes are rejected during retrieval.

### 3.6 Memory Lifecycle Management

The memory allocation class implements `AutoCloseable`.

The pricing engine uses Java's try-with-resources mechanism to manage the memory lifecycle.

When execution exits the try-with-resources block, `close()` is invoked automatically. The Arena is closed, releasing the native memory allocated by it.

The current implementation uses a confined Arena because the initial test scenario executes on a single thread.

---

## 4. Project Architecture

The current implementation follows an interface-based design.

| Class / Interface | Responsibility |
|---|---|
| `OffHeapMemoryAllocation` | Allocates and releases native memory and provides access to the MemorySegment |
| `OffHeapTickStorage` | Stores, retrieves and displays market ticks |
| `TickStorage` | Defines the operations exposed by the tick storage implementation |
| `PricingEngine` | Main application entry point and execution coordinator |

### Execution Flow

```text
                  PricingEngine
                        |
                        |
                   TickStorage
                    Interface
                        |
                        |
                OffHeapTickStorage
                        |
                        |
              OffHeapMemoryAllocation
                        |
                        |
                      Arena
                        |
                        |
                  MemorySegment
                        |
               -------------------
               |                 |
            Write Data       Read Data
               |                 |
               -------------------
                        |
                        |
                 Console Output
```

---

## 5. Current Execution Scenario

The current application follows this sequence:

1. Allocate 256 MB of off-heap memory.
2. Define 10 manually supplied market tick records.
3. Insert the records into `MemorySegment`.
4. Retrieve the records directly from off-heap memory.
5. Display all retrieved ticks in a formatted console table.
6. Release native memory when execution finishes.

### Sample Console Output

```text
Successfully allocated 256 MB of off-heap memory.

Total ticks inserted: 10

=============== OFF-HEAP TICK DATA ===============

Index Timestamp        Bid          Ask          Bid Qty     Ask Qty
---------------------------------------------------------------------
0     1733900000000    2450.50      2451.00      1000        1200
1     1733900001000    2451.00      2451.50      1500        900
2     1733900002000    2451.25      2451.75      1200        1100
3     1733900003000    2452.00      2452.50      1800        1400
4     1733900004000    2451.75      2452.25      900         1000
5     1733900005000    2452.50      2453.00      2000        1700
6     1733900006000    2453.00      2453.50      1600        1500
7     1733900007000    2452.75      2453.25      1300        1250
8     1733900008000    2453.50      2454.00      2200        1900
9     1733900009000    2454.00      2454.50      2500        2100

---------------------------------------------------------------------
Total ticks displayed: 10

Off-heap memory released.
```

The prices and quantities above are manually defined test data.

---

## 6. Development Roadmap

The project is being developed incrementally, starting with reliable off-heap storage before introducing more complex pricing-engine operations.

| Stage | Implementation | Status |
|---|---|---|
| 1 | Insert 10 manually defined ticks into off-heap memory | Completed |
| 2 | Retrieve ticks directly from MemorySegment | Completed |
| 3 | Display retrieved ticks in a console table | Completed |
| 4 | Validate retrieved values, offsets and record boundaries | Pending |
| 5 | Calculate spread, mid-price and quantities | Pending |
| 6 | Implement basic risk calculations, Delta and Gamma | Pending |
| 7 | Introduce variable tick volumes | Pending |
| 8 | Implement dynamic memory using chunk allocation and reclamation | Pending |
| 9 | Introduce concurrent ingestion and calculation operations | Pending |
| 10 | Integrate actual market data feeds | Pending |

---

## 7. Current Limitations

The current implementation is an initial off-heap storage prototype.

- Market ticks are manually defined rather than collected from a live market feed.
- The application currently executes in a single-threaded environment.
- Memory allocation uses a fixed 256 MB segment.
- Dynamic memory allocation and reclamation are not yet implemented.
- Financial calculations and risk metrics are not yet implemented.
- Native library interoperability is a future development objective.

These capabilities will be introduced incrementally as the project develops.

---

## 8. Objective

The long-term objective is to establish an efficient off-heap data-management layer that can support high-volume market data ingestion and provide market tick data to quantitative pricing and risk calculation components.

The project will progressively explore:

- Efficient native memory management.
- Reliable market data storage and retrieval.
- Financial calculations and risk metrics.
- Dynamic memory allocation and reclamation.
- Concurrent market data ingestion and calculations.
- Native interoperability with external libraries.
- Integration with actual market data feeds.

---

**Project Status:** Initial off-heap allocation, manual tick insertion, retrieval and console display successfully implemented.

For detailed explanations of the memory layout, allocation lifecycle, data insertion and retrieval operations, see [`docs/implementationDetails.md`](docs/implementationDetails.md).