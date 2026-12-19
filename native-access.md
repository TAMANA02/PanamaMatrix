# Native Access to Off-Heap Market Data (Java 25 Project Panama)

This document explains how Java applications and native C/C++ libraries can access market data stored in `OffHeapFloatStorage`.

It follows the storage interfaces currently being developed in this repository. The Java storage API is the existing integration boundary. `NativeMathBridge` and the native processing examples are the proposed next integration step.

> **Implementation status:** Java-side native allocation, Structure of Arrays (SoA) storage, sequence-based reads and contiguous batch views are part of the current implementation. The C/C++ bridge is the next development step and has not yet been integrated into the application.

---

## 1. Why expose off-heap memory to C/C++?

The application allocates native memory using Java's Foreign Function and Memory (FFM) API.

`OffHeapFloatStorage` divides this allocation into separate typed memory regions and stores incoming market data directly in those regions.

A native C/C++ function can receive the address of one of these regions and process the values directly.

This avoids allocating another C/C++ buffer and copying the same market data into it before every calculation.

This approach provides a **zero-copy data hand-off** between Java and native code. It does not automatically guarantee better performance. Performance must be measured against equivalent Java scalar and Java Vector API implementations.

### Intended data flow

```text
Dummy generator / Future market-data source
                    |
                    v
           OffHeapFloatStorage
                    |
          readContiguousBatch(...)
                    |
                    v
           MarketDataBatch
                    |
                    v
            NativeMathBridge
             (Java 25 FFM)
                    |
                    v
            Native C / C++
                    |
                    v
          Pricing / Risk Results
```

---

## 2. Current off-heap storage layout

The active storage design uses one native allocation with a **Structure of Arrays (SoA)** architecture.

Each market-data field has its own contiguous memory region.

| Region | Java Type | C/C++ Type | Bytes per Observation |
|---|---|---|---:|
| Timestamps | `long` | `int64_t` | 8 |
| Bid Prices | `float` | `float` | 4 |
| Ask Prices | `float` | `float` | 4 |
| Bid Quantities | `long` | `int64_t` | 8 |
| Ask Quantities | `long` | `int64_t` | 8 |
| **Total** | | | **32 bytes** |

For a capacity of `N` observations:

```text
Total Memory = N × 32 bytes
```

This excludes allocator and application bookkeeping.

Timestamps and quantities remain 64-bit integers. They should not be converted to `float`, because a 32-bit floating-point value cannot represent all large integer values exactly.

---

## 3. Current Java storage interface

The following methods represent the current storage access interface.

Application code and the native bridge should use these methods rather than accessing internal memory offsets directly.

### OffHeapFloatStorage

| Method | Purpose | When to Use |
|---|---|---|
| `read(long logicalIndex)` | Reads one retained observation using its logical position. | Reading individual records. |
| `readBySequence(long sequence)` | Retrieves an observation using its sequence number and returns `Optional<StoredMarketData>`. | Accessing a specific observation. |
| `findByTimestamp(long timestamp)` | Searches for an observation using its timestamp. | Occasional timestamp lookups. |
| `readContiguousBatch(long firstSequence, long maxElements)` | Returns a contiguous, read-only batch view of available observations. | Passing batches to the mathematical engine or native functions. |
| `getBidPricesView()` | Exposes a read-only view of the bid-price region. | Inspecting bid-price storage. |
| `getAskPricesView()` | Exposes a read-only view of the ask-price region. | Inspecting ask-price storage. |

**Important:** `findByTimestamp()` currently uses a linear search. It is suitable for smaller test datasets but may require a separate indexing strategy for millions of observations.

### StoredMarketData

`StoredMarketData` represents one retrieved market-data observation.

Its record components provide:

- Sequence number
- Timestamp
- Bid price
- Ask price
- Bid quantity
- Ask quantity

Reading one observation creates a normal Java value object. It is useful for application logic and displaying individual records.

For native processing, use `MarketDataBatch` instead.

### MarketDataBatch

`MarketDataBatch` represents a contiguous range of observations using read-only slices of the existing native allocation.

| Accessor | Meaning |
|---|---|
| `firstSequence()` | Sequence number of the first observation. |
| `elementCount()` | Number of observations in the batch. |
| `timestamps()` | Read-only timestamp memory view. |
| `bidPrices()` | Read-only bid-price memory view. |
| `askPrices()` | Read-only ask-price memory view. |
| `bidQuantities()` | Read-only bid-quantity memory view. |
| `askQuantities()` | Read-only ask-quantity memory view. |

The batch also provides indexed accessors:

```java
timestampAt(index);
bidAt(index);
askAt(index);
bidQtyAt(index);
askQtyAt(index);
```

These methods are useful for Java-side inspection and validation.

The memory views share the existing native allocation. Creating these slices does not copy the underlying market-data values into separate arrays or buffers.

### Sequence and ring-buffer behaviour

The storage uses a ring buffer. When its capacity is reached, newly inserted observations overwrite the oldest retained slots.

Sequence numbers continue increasing even when physical slots are reused.

- `read(logicalIndex)` accesses the currently retained observations in logical order.
- `readBySequence(sequence)` retrieves an observation using its sequence number.
- A sequence that has already been overwritten is rejected.
- A future sequence that has not yet been written produces an empty result.
- `readContiguousBatch(firstSequence, maxElements)` returns a batch limited by the requested count, available observations and physical ring-buffer boundary.

If a requested chronological range crosses the physical end of the ring buffer, process the first returned batch and request the next one using:

```java
nextSequence = batch.firstSequence() + batch.elementCount();
```

For native processing, prefer `readContiguousBatch()` rather than passing the entire physical bid or ask region and assuming it is in chronological order.

---

## 4. Reading data using the current Java interface

### Read one observation by sequence

```java
storage.readBySequence(sequence).ifPresentOrElse(
    data -> System.out.println(
        "Sequence: " + data.sequence()
            + ", Bid: " + data.bid()
            + ", Ask: " + data.ask()
    ),
    () -> System.out.println(
        "Sequence has not been written yet."
    )
);
```

### Obtain a contiguous batch

```java
var batchResult =
    storage.readContiguousBatch(firstSequence, 1024);

if (batchResult.isPresent()) {

    MarketDataBatch batch = batchResult.get();

    System.out.println(
        "First sequence: " + batch.firstSequence()
    );

    System.out.println(
        "Batch size: " + batch.elementCount()
    );

    System.out.println(
        "First bid: " + batch.bidAt(0)
    );
}
```

The returned `MarketDataBatch` contains views over the existing native allocation.

---

## 5. Native C function example

Begin with a simple native function that calculates the average bid price.

This is a useful first integration test because its result can be compared against a Java scalar calculation.

Create:

`native/native_math.c`

```c
#include <stdint.h>

/*
 * Reads bid prices directly from memory owned by Java.
 *
 * The pointer is borrowed.
 * Native code must not free or retain this pointer.
 */

double calculate_average_bid(
    const float* bids,
    int64_t count
) {

    if (bids == 0 || count <= 0) {
        return 0.0;
    }

    double sum = 0.0;

    for (int64_t i = 0; i < count; i++) {
        sum += (double) bids[i];
    }

    return sum / (double) count;
}
```

The `const float*` parameter indicates that the function only reads the bid-price values.

The native function does not own the memory and must not call `free()` on it.

### C++ equivalent

When implementing the same function in C++, use C linkage so that the exported function name is available to Java's symbol lookup.

```cpp
#include <cstdint>

extern "C" double calculate_average_bid(
    const float* bids,
    std::int64_t count
) {

    if (bids == nullptr || count <= 0) {
        return 0.0;
    }

    double sum = 0.0;

    for (std::int64_t i = 0; i < count; ++i) {
        sum += static_cast<double>(bids[i]);
    }

    return sum / static_cast<double>(count);
}
```

On Windows, ensure that the compiler and linker export the function symbol from the DLL. Depending on the toolchain, this may require an export definition or compiler-specific export annotation.

---

## 6. Build the native library

Build the native library for the same operating system and CPU architecture as the JVM that will load it.

### Linux

```bash
gcc -O3 -fPIC -shared native/native_math.c -o native/libnative_math.so
```

### Windows with MinGW GCC

```powershell
gcc -O3 -shared native/native_math.c -o native/native-math.dll
```

### macOS

```bash
clang -O3 -fPIC -dynamiclib native/native_math.c -o native/libnative_math.dylib
```

For C++ source files, use `g++` or `clang++` with the `.cpp` source file.

These commands are starting points. Compiler flags and symbol-export settings may need adjustments for the installed toolchain.

---

## 7. Java 25 FFM bridge

Keep native integration in a separate class.

Its responsibility is to load the native library and invoke its exported functions. It should not allocate or close the market-data storage.

Suggested location:

```text
src/main/java/nativebridge/NativeMathBridge.java
```

### Example Java implementation

This example connects Java to the C function `calculate_average_bid()`.

```java
package nativebridge;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;

import java.lang.invoke.MethodHandle;
import java.nio.file.Path;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

public final class NativeMathBridge implements AutoCloseable {

    private final Arena libraryArena;

    private final MethodHandle calculateAverageBidHandle;

    public NativeMathBridge(Path nativeLibraryPath) {

        this.libraryArena = Arena.ofShared();

        try {

            SymbolLookup library =
                SymbolLookup.libraryLookup(
                    nativeLibraryPath.toAbsolutePath(),
                    libraryArena
                );

            MemorySegment functionAddress =
                library.findOrThrow("calculate_average_bid");

            Linker linker = Linker.nativeLinker();

            this.calculateAverageBidHandle =
                linker.downcallHandle(
                    functionAddress,
                    FunctionDescriptor.of(
                        JAVA_DOUBLE,
                        ADDRESS,
                        JAVA_LONG
                    )
                );

        } catch (RuntimeException | Error exception) {

            libraryArena.close();

            throw exception;
        }
    }

    /**
     * Calculates the average of contiguous bid prices.
     *
     * The supplied MemorySegment must remain alive
     * and unchanged for the duration of the native call.
     */
    public double calculateAverageBid(
            MemorySegment bidPrices,
            long count
    ) throws Throwable {

        if (bidPrices == null || !bidPrices.isNative()) {

            throw new IllegalArgumentException(
                "A native bid-price MemorySegment is required."
            );
        }

        if (count <= 0) {

            throw new IllegalArgumentException(
                "Count must be greater than zero."
            );
        }

        long requiredBytes =
            Math.multiplyExact(count, Float.BYTES);

        if (bidPrices.byteSize() < requiredBytes) {

            throw new IllegalArgumentException(
                "The bid-price segment is smaller than the requested count."
            );
        }

        /*
         * ADDRESS uses MemorySegment as its Java carrier.
         * The native function receives the address of this segment.
         */
        return (double) calculateAverageBidHandle.invokeExact(
            bidPrices,
            count
        );
    }

    @Override
    public void close() {

        // Releases the native library lookup lifetime.
        // This does not close the market-data storage Arena.
        libraryArena.close();
    }
}
```

### FFM type mapping

| Native Function Type | Java FFM Layout | Java Carrier |
|---|---|---|
| `const float* bids` | `ADDRESS` | `MemorySegment` |
| `int64_t count` | `JAVA_LONG` | `long` |
| `double` return value | `JAVA_DOUBLE` | `double` |

The C function signature and Java `FunctionDescriptor` must match.

Incorrect native signatures or invalid pointers can crash the JVM or corrupt memory. Treat native calls as an unsafe boundary and validate all lengths and lifetimes before calling them.

---

## 8. Pass MarketDataBatch to the native bridge

The following example uses the current storage interface:

- `readContiguousBatch(...)`
- `batch.bidPrices()`
- `batch.elementCount()`

Create a separate class:

`NativeBatchProcessor.java`

```java
import java.util.Optional;

import nativebridge.NativeMathBridge;
import storage.numeric.MarketDataBatch;
import storage.numeric.OffHeapFloatStorage;

public final class NativeBatchProcessor {

    private NativeBatchProcessor() {
    }

    public static void processOneBatch(
            OffHeapFloatStorage storage,
            NativeMathBridge nativeMath,
            long firstSequence,
            long maxElements
    ) throws Throwable {

        Optional<MarketDataBatch> result =
            storage.readContiguousBatch(
                firstSequence,
                maxElements
            );

        if (result.isEmpty()) {

            System.out.println(
                "No market-data batch is available."
            );

            return;
        }

        MarketDataBatch batch = result.get();

        double averageBid =
            nativeMath.calculateAverageBid(
                batch.bidPrices(),
                batch.elementCount()
            );

        System.out.println(
            "First sequence: " + batch.firstSequence()
        );

        System.out.println(
            "Processed observations: " + batch.elementCount()
        );

        System.out.println(
            "Average bid: " + averageBid
        );
    }
}
```

Create one `NativeMathBridge` for the processing session and reuse it for multiple batches. Do not load and unload the native library for every batch.

### Keep the allocator alive during processing

The native library and the off-heap storage have separate lifetimes.

The following is a lifecycle illustration:

```java
OffHeapMemoryAllocation allocation =
    new OffHeapMemoryAllocation();

try (
    NativeMathBridge nativeMath =
        new NativeMathBridge(
            Path.of("native", "libnative_math.so")
        )
) {

    allocation.allocateMemory();

    OffHeapFloatStorage storage =
        new OffHeapFloatStorage(
            allocation.getAllocatedSegment(),
            4096
        );

    /*
     * Keep this scope alive while:
     * 1. Market data is being inserted.
     * 2. Batches are being retrieved.
     * 3. Native functions are processing the batches.
     *
     * Invoke NativeBatchProcessor.processOneBatch(...)
     * whenever a batch is ready.
     */

} finally {

    // Close storage only after native processing has stopped.
    allocation.close();
}
```

This example uses the Linux library filename. Substitute the `.dll` or `.dylib` filename on Windows or macOS.

The constructor, package imports and allocation lifecycle must match the current project source.

If the application already creates the allocator and storage elsewhere, reuse those objects rather than creating another allocation.

---

## 9. Extending the native function to all five regions

After the single-region proof of concept works, the C/C++ function can accept all five memory regions.

```c
#include <stdint.h>

void process_market_data(
    const int64_t* timestamps,
    const float* bids,
    const float* asks,
    const int64_t* bid_quantities,
    const int64_t* ask_quantities,
    int64_t count
);
```

The corresponding Java descriptor contains five pointer arguments and one 64-bit count argument.

```java
FunctionDescriptor.ofVoid(
    ADDRESS,
    ADDRESS,
    ADDRESS,
    ADDRESS,
    ADDRESS,
    JAVA_LONG
);
```

The method-handle invocation passes the five corresponding batch segments followed by the observation count:

```java
processMarketDataHandle.invokeExact(
    batch.timestamps(),
    batch.bidPrices(),
    batch.askPrices(),
    batch.bidQuantities(),
    batch.askQuantities(),
    batch.elementCount()
);
```

The actual method handle must be created using this descriptor and the exported native symbol.

Validate the byte size of every region, not only the bid-price region.

---

## 10. Memory lifetime, ownership and thread safety

These rules are essential for safe native access.

### Keep the storage Arena alive

Every batch segment is backed by the allocator's native memory.

The allocator's Arena must remain open for the complete duration of the native call.

Do not close the storage allocator immediately after generating dummy observations.

The intended lifecycle is:

```text
Create OffHeapMemoryAllocation
              |
              v
Allocate native MemorySegment
              |
              v
Create OffHeapFloatStorage
              |
              v
Generate / ingest market data
              |
              v
Read a contiguous MarketDataBatch
              |
              v
Call native C/C++ function synchronously
              |
              v
Repeat until developer requests shutdown
              |
              v
Close the storage allocation's Arena
```

### Java owns the allocation

The native function receives a borrowed pointer.

It must not call `free()`, `delete`, or otherwise release memory allocated and owned by Java's Arena.

The Java allocator remains responsible for releasing the allocation.

The native function must not retain the pointer after the downcall returns unless a separate lifetime and ownership protocol is implemented.

Never cache the pointer and use it after the Java Arena has been closed.

### Batch views are borrowed views, not snapshots

A `MarketDataBatch` refers to slots inside the ring buffer.

It does not reserve those slots or prevent them from being overwritten.

If the producer reuses those slots, an earlier batch view can observe changed values.

For the current single-threaded session, finish processing the batch before issuing another operation that can overwrite its slots.

Before introducing an independent producer and consumer, implement a safe slot-ownership or producer/consumer coordination protocol.

### Current confined-Arena limitation

The current allocator uses:

```java
Arena.ofConfined()
```

This is intended for access from its owner thread.

A synchronous native downcall made from that same Java thread is compatible with the current design.

A confined Arena does not support handing its segment to an unrelated Java thread.

Moving to:

```java
Arena.ofShared()
```

may allow multiple Java threads to access the segment, but it does **not** automatically make ring-buffer reads and writes race-free.

Sequence coordination, slot ownership, locks or another suitable producer/consumer protocol are still required.

### Read-only Java views and native writes

`MarketDataBatch` exposes read-only Java views to discourage Java callers from modifying data through the batch.

However, a Java read-only view does not provide hardware memory protection against native code.

The C/C++ interface should use `const` pointers for read-only inputs and must not write to those regions.

---

## 11. Enable native access when running Java

The FFM library lookup and downcall operations use restricted native interoperation APIs.

When running on the class path, enable native access for the unnamed module:

```bash
java --enable-native-access=ALL-UNNAMED -cp target/classes app.PricingEngine
```

In IntelliJ IDEA, add this to the Run Configuration's **VM options**:

```text
--enable-native-access=ALL-UNNAMED
```

Use the correct main class for the program being run.

For named Java modules, enable native access for the module that calls the restricted APIs instead.

The FFM API is finalized in Java 22 and later. This Java 25 FFM example does not require `--enable-preview` for the FFM API.

---

## 12. Validation and performance plan

Before connecting the complete mathematical engine, validate the native boundary with deterministic data.

1. Insert known observations into `OffHeapFloatStorage`.
2. Obtain a batch using `readContiguousBatch(firstSequence, maxElements)`.
3. Calculate the average bid in Java using a scalar loop over the batch.
4. Calculate the average bid through the native C function using `batch.bidPrices()`.
5. Compare both results using an explicitly selected floating-point tolerance.
6. Repeat with different batch sizes and after ring-buffer wraparound.
7. Extend the native function to all five regions only after the first integration test succeeds.

### Performance comparison

Compare equivalent workloads:

- Java scalar implementation.
- Java Vector API implementation.
- Native C implementation.
- Native C++ implementation, if a separate C++ implementation is being evaluated.

Record the following information:

| Metric | Description |
|---|---|
| JDK | Java version used |
| Compiler | C/C++ compiler and optimization flags |
| CPU | Processor model |
| Operating System | OS and architecture |
| Dataset Size | Number of observations |
| Warm-up Iterations | Number of preliminary runs |
| Measurement Iterations | Number of recorded runs |
| Throughput | Observations processed per second |
| Latency | Time required per operation |

State whether data generation is included in the measurements.

Do not compare a Java run that includes dummy-data generation against a native run that only calculates over pre-existing data.

---

## 13. Suggested project structure

```text
OffHeapEngine/
│
├── docs/
│   └── native-memory-access.md
│
├── native/
│   └── native_math.c
│
└── src/
    ├── main/
    │   └── java/
    │       ├── app/
    │       │
    │       ├── memory/
    │       │   ├── MemorySizeSelector.java
    │       │   └── OffHeapMemoryAllocation.java
    │       │
    │       ├── nativebridge/
    │       │   └── NativeMathBridge.java
    │       │
    │       └── storage/
    │           └── numeric/
    │               ├── OffHeapFloatStorage.java
    │               ├── StoredMarketData.java
    │               └── MarketDataBatch.java
    │
    └── test/
        └── java/
            ├── testdata/
            │   └── DummyMarketDataGenerator.java
            │
            └── validation/
                ├── FloatStorageValidation.java
                └── FloatStorageSession.java
```

`NativeMathBridge.java` is the next integration component.

The exact package declarations and folder capitalization must remain consistent with the existing source files.

The native library binary is generally a build output. Commit the C/C++ source and build instructions so contributors can reproduce the library for their platform.

---

## 14. Current implementation status

| Component | Status |
|---|---|
| Native allocation managed by Java Arena | Implemented |
| SoA timestamp, price and quantity regions | Implemented |
| Single-record Java reads | Implemented |
| Sequence-based Java reads | Implemented |
| Contiguous batch views | Implemented |
| Native C/C++ example source | Documented as a proof of concept |
| `NativeMathBridge` integrated into project | Planned |
| Native processing of all five regions | Planned |
| Concurrent ingestion and native consumption | Not implemented |
| Scalar / Vector API / native performance comparison | Planned |

### Recommended next milestone

Build the small average-bid C library and implement `NativeMathBridge`.

Call the native function synchronously using:

```java
batch.bidPrices()
```

and:

```java
batch.elementCount()
```

Keep the storage Arena open throughout the native call.

Compare the native result with a Java scalar calculation using the same input data.

Once the pointer hand-off is validated, extend the bridge to all five memory regions and integrate the teammate's mathematical processing engine.

---

## References

- [Java 25 MemorySegment API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/MemorySegment.html)
- [Java 25 Arena API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html)
- [Java 25 Linker API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Linker.html)
- [Java 25 SymbolLookup API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/SymbolLookup.html)
- [Java 25: Memory Segments and Arenas](https://docs.oracle.com/en/java/javase/25/core/memory-segments-and-arenas.html)
- [Java 25: Restricted Methods and Native Access](https://docs.oracle.com/en/java/javase/25/core/restricted-methods.html)