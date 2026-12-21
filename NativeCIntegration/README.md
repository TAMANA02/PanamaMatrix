# Module 3 – Native C Library & FFM Bindings (`NativeCIntegration`)

> **Maintenance Rule:** Update this `README.md` whenever any Module 3 C header, C implementation, Java FFM binding, or integration interface changes. Keep implemented functionality strictly separated from planned work.

---

## 1. Module 3 Objectives

Module 3 (`NativeCIntegration`) bridges Java 25's **Foreign Function & Memory (FFM) API** (`java.lang.foreign`) to a lightweight, compiled **Windows x64 C shared library (DLL)** for high-throughput, zero-copy quantitative market calculations.

Primary objectives:
- Eliminate JNI boilerplate and Java heap-array copying (`float[]` / `double[]`) when computing market metrics over off-heap native buffers.
- Provide a strictly typed, memory-safe FFM downcall boundary (`SymbolLookup`, `Linker`, `FunctionDescriptor`, `MethodHandle`) in Java 25 LTS.
- Enforce defensive pre-call and in-C validation so invalid or non-finite market inputs never corrupt or partially populate output buffers.
- Keep memory ownership cleanly decoupled so Module 3 never closes or mutates arenas owned by Module 1 (`OffHeapEngine`).

---

## 2. Why This Integration Is Needed & Component Responsibilities

### Why Module 1 and Module 3 Are Integrated

- **Clear separation of responsibilities:** Module 1 (`OffHeapEngine`) owns off-heap market-data ingestion, storage layout, and circular-buffer management. Module 3 (`NativeCIntegration`) owns native C calculations and FFM bindings.
- **Java FFM instead of JNI:** Java 25's FFM API replaces JNI boilerplate and custom C glue code with pure-Java downcall bindings (`Linker`, `FunctionDescriptor`, `MethodHandle`), strict static type checking, and deterministic `Arena` lifetime/bounds checks.
- **Zero-copy input access:** Passing native `MemorySegment` views for `bidPrices` and `askPrices` directly across the FFM boundary avoids copying price arrays into Java heap arrays (`float[]`).
- **Explicit memory ownership:** Module 1 retains ownership of its storage arena, `NativeLibrary` owns only its symbol-lookup arena, and `BatchResult` owns only the output buffers allocated for a single batch call.

### Module 1 – `OffHeapEngine` (Existing Teammate Implementation)

- `OffHeapEngine/src/main/java/memory/OffHeapMemoryAllocation.java`: Allocates a 64-byte-aligned off-heap memory block through a confined `Arena` (`Arena.ofConfined()`) using a size selected by `MemorySizeSelector`, and exposes it via `getAllocatedSegment()`. It passes that backing segment to `OffHeapFloatStorage` and owns its release via `close()`.
- `OffHeapEngine/src/main/java/storage/numeric/OffHeapFloatStorage.java`: Partitions the backing `MemorySegment` into five separate off-heap regions (`timestamps`, `bids`, `asks`, `bidQuantities`, `askQuantities`) at 32 bytes per observation and manages circular-buffer storage states (`APPENDING`, `NEAR_CAPACITY` at 95%, and `CYCLIC_REUSE`). Exposes contiguous, read-only slice batches through `readContiguousBatch(firstSequence, maximumElements)`.
- `OffHeapEngine/src/main/java/storage/numeric/MarketDataBatch.java`: Java `record` representing a contiguous batch of observations with `firstSequence`, `elementCount`, and five read-only `MemorySegment` views plus indexed accessors (`timestampAt`, `bidAt`, `askAt`, `bidQtyAt`, `askQtyAt`). Passed into Module 3's `MarketDataBatchProcessor.process(MarketDataBatch)`.
- `OffHeapEngine/src/main/java/storage/numeric/StoredMarketData.java`: Java `record` representing a single stored market-data observation (`sequence`, `timestamp`, `bid`, `ask`, `bidQty`, `askQty`). Returned by single-record reads in `OffHeapFloatStorage` (`read`, `readBySequence`, `findByTimestamp`) and not passed directly to Module 3's batch calculation.

### Module 3 – `NativeCIntegration`

- `NativeCIntegration/native/include/panama_native.h`: Declares Windows x64 DLL export/calling-convention macros, `PM_STATUS_*` return codes, and the `pm_calculate_market_metrics` C contract. Included by `panama_native.c` and mirrored by `NativeBindings` and `NativeMathService`.
- `NativeCIntegration/native/src/panama_native.c`: Implements two-pass validation (pointers, count, buffer non-overlap, finite and valid prices) and calculates `spread` and `mid_price` directly into caller-owned output arrays using the `bid_prices` and `ask_prices` inputs. Returns a `PM_STATUS_*` code to `NativeBindings`.
- `NativeCIntegration/src/main/java/nativeintegration/NativeLibrary.java`: Loads `panama_native.dll` via `SymbolLookup.libraryLookup(...)`, owns a dedicated `Arena.ofShared()` for symbol-lookup lifetime, resolves `pm_calculate_market_metrics`, and implements `AutoCloseable`. Supplies the resolved function symbol address to `NativeBindings`.
- `NativeCIntegration/src/main/java/nativeintegration/NativeBindings.java`: Connects Java to C through the FFM API (`Linker.nativeLinker()`, `FunctionDescriptor`, downcall `MethodHandle`) and performs `invokeExact(...)`. Called by `NativeMathService`.
- `NativeCIntegration/src/main/java/nativeintegration/NativeMathService.java`: Validates `elementCount` and all four `MemorySegment` arguments (non-null, native, alive, byte size, output writability, and non-overlap), invokes `NativeBindings.calculateMarketMetrics(...)`, and maps native status codes to Java exceptions. Called by `MarketDataBatchProcessor` or directly by standalone callers/tests.
- `NativeCIntegration/src/main/java/nativeintegration/MarketDataBatchProcessor.java`: Module 3 adapter that connects Module 1's `MarketDataBatch` to `NativeMathService`. It passes `batch.bidPrices()` and `batch.askPrices()` straight through without copying, allocates two native float output buffers from a fresh confined `Arena`, invokes `NativeMathService`, and returns a `BatchResult` (closing the output arena immediately on failure).
- `BatchResult` (inner class `MarketDataBatchProcessor.BatchResult` inside `MarketDataBatchProcessor.java`): `AutoCloseable` holder that owns the separate confined output `Arena` for `spreads` and `midPrices`. Exposes read-only native `MemorySegment` views and indexed getters (`spreadAt`, `midPriceAt`), verifies scope liveness on access, and closes only its own output buffers.
- `NativeCIntegration/src/test/java/nativeintegration/NativeIntegrationRuntimeTest.java`: Standalone Java 25 test harness that tests Module 3 independently against the compiled DLL (1 positive calculation + 13 negative validation and lifecycle scenarios).
- `NativeCIntegration/src/test/java/nativeintegration/MarketDataBatchIntegrationTest.java`: Standalone Java 25 integration test verifying the real Module 1 → Module 3 flow across a circular-buffer wraparound using two contiguous batches and the compiled DLL.

---

## 3. Integration Architecture

End-to-end component flow across Module 1 (`OffHeapEngine`) and Module 3 (`NativeCIntegration`):

`OffHeapMemoryAllocation` → `OffHeapFloatStorage` → `MarketDataBatch` → `MarketDataBatchProcessor` → `NativeMathService` → `NativeBindings` → `Native C Library` → `BatchResult`

```mermaid
flowchart TD
    Alloc["OffHeapMemoryAllocation"] -->|"getAllocatedSegment()"| Storage["OffHeapFloatStorage"]
    Storage -->|"readContiguousBatch()"| Batch["MarketDataBatch"]
    Batch -->|"read-only bid/ask segments"| Proc["MarketDataBatchProcessor"]
    Proc -->|"allocates output buffers; invokes"| Service["NativeMathService"]
    Service -->|"validated segments & count"| Bindings["NativeBindings"]
    Lib["NativeLibrary"] -->|"resolved symbol"| Bindings
    Bindings -->|"FFM downcall"| Native["Native C Library (panama_native.dll)"]
    Native -->|"status code (outputs written in place)"| Bindings
    Bindings -->|"int status"| Service
    Service -->|"void or exception"| Proc
    Proc -->|"wraps output Arena & read-only views"| Result["BatchResult"]
```

In execution order, the native C function writes spread and mid-price outputs directly into the processor-allocated output buffers and returns its status code synchronously back through `NativeBindings` and `NativeMathService` to `MarketDataBatchProcessor`. On `PM_STATUS_OK` (`0`), `MarketDataBatchProcessor` wraps the output `Arena` and read-only output views in `BatchResult` and returns it to the caller. (`MarketDataBatchIntegrationTest` allocates a small confined native segment directly with `Arena.ofConfined()` in place of `OffHeapMemoryAllocation` to test circular-buffer wraparound deterministically.)

---

## 4. Java-to-C Data Flow

1. **Off-Heap Input Preparation (Module 1 or Standalone Caller):** Module 1 allocates off-heap memory (e.g., via `OffHeapMemoryAllocation`), stores observations in `OffHeapFloatStorage`, and exposes a contiguous `MarketDataBatch` whose read-only `bidPrices` and `askPrices` slices point directly into off-heap storage. Standalone callers of `NativeMathService` may instead pass their own native `MemorySegment` buffers (each at least `elementCount * 4` bytes). No Java heap arrays are used as intermediate storage.
2. **Output Buffer Setup (`MarketDataBatchProcessor`, when using the adapter):** Allocates two writable native float buffers (`spreads`, `midPrices`) from a new `Arena.ofConfined()` sized to `elementCount * Float.BYTES`. If validation or the native call fails, that output arena is closed immediately before rethrowing.
3. **Java Guard Checks (`NativeMathService`):**
   - Verifies `elementCount > 0` and `elementCount * 4` does not overflow `long`.
   - Verifies all four `MemorySegment` instances are non-null, off-heap (`isNative()`), backed by live scopes (`scope().isAlive()`), and large enough (`byteSize() >= elementCount * 4`).
   - Verifies `spreads` and `midPrices` are writable (`!isReadOnly()`).
   - Verifies output segments do not overlap input segments or each other in native virtual address space.
4. **FFM Downcall (`NativeBindings`):**
   - `MethodHandle.invokeExact(...)` marshals each `MemorySegment` directly as a 64-bit native pointer (`ValueLayout.ADDRESS`) and `elementCount` as a 64-bit signed integer (`ValueLayout.JAVA_LONG`).
5. **Native Validation & Computation (`panama_native.c`):**
   - Re-checks `NULL` pointers, `element_count`, byte-size bounds, and pointer range overlap.
   - **Pass 1:** Scans all `element_count` observations to verify `!isnan`/`!isinf` (`isfinite`) and `bid > 0`, `ask > 0`, `ask >= bid`. If any element fails, returns an error status immediately without modifying output memory.
   - **Pass 2:** Computes `spread = ask - bid` and `mid_prices[i] = bid + (spread / 2.0f)` directly in the caller/processor-owned output buffers.
6. **Status Interpretation & Result Return (`NativeMathService` → `MarketDataBatchProcessor`):**
   - Returns cleanly on `0` (`PM_STATUS_OK`), or throws an `IllegalArgumentException` / `IllegalStateException` explaining the negative status code.
   - When called through `MarketDataBatchProcessor`, returns `BatchResult` containing read-only views over the newly populated `spreads` and `midPrices` buffers.

---

## 5. Folder Structure

```text
NativeCIntegration/
│
├── README.md                                    # Central Module 3 documentation
│
├── native/
│   ├── include/
│   │   └── panama_native.h                      # Public C API, macros, and status codes
│   │
│   └── src/
│       └── panama_native.c                      # Native market metric implementation
│
└── src/
    ├── main/
    │   └── java/
    │       └── nativeintegration/
    │           ├── NativeLibrary.java                   # DLL loader & dedicated library Arena
    │           ├── NativeBindings.java                  # FFM Linker, FunctionDescriptor, MethodHandle
    │           ├── NativeMathService.java               # Validated Java service & status mapper
    │           └── MarketDataBatchProcessor.java        # Module 1 adapter & inner BatchResult class
    └── test/
        └── java/
            └── nativeintegration/
                ├── NativeIntegrationRuntimeTest.java    # Permanent standalone Module 3 test harness
                └── MarketDataBatchIntegrationTest.java  # Module 1 -> Module 3 integration test
```

---

## 6. C Function Documentation

### `pm_calculate_market_metrics`

Declared in [panama_native.h](native/include/panama_native.h) and implemented in [panama_native.c](native/src/panama_native.c):

```c
PM_NATIVE_EXPORT int32_t PM_NATIVE_CALL pm_calculate_market_metrics(
    const float* bid_prices,
    const float* ask_prices,
    float* spreads,
    float* mid_prices,
    int64_t element_count
);
```

- **Export & Calling Convention:**
  - `PM_NATIVE_EXPORT` expands to `__declspec(dllexport)` on Windows (`_WIN32`).
  - `PM_NATIVE_CALL` expands to `__cdecl` on Windows, matching the Windows x64 C ABI used by `Linker.nativeLinker()`.
- **Formulas (`float` precision):**
  - `spread = ask - bid`
  - `mid_price = bid + (spread / 2.0f)`
- **Guarantees:**
  - Fixed-width integer types (`int32_t`, `int64_t`) from `<stdint.h>`.
  - `bid_prices` and `ask_prices` are `const float*` and never modified.
  - No pointers are stored globally or retained after the function returns.
  - Two-pass execution validates all `element_count` observations before writing a single output value.
  - Zero temporary heap allocations or redundant buffer copies.

---

## 7. Native Status Codes

Defined in [panama_native.h](native/include/panama_native.h) and mirrored as constants in [NativeMathService.java](src/main/java/nativeintegration/NativeMathService.java):

| Constant (C) | Constant (Java) | Value | Meaning |
|---|---|---:|---|
| `PM_STATUS_OK` | `STATUS_OK` | `0` | All observations validated and metrics written successfully. |
| `PM_STATUS_NULL_POINTER` | `STATUS_NULL_POINTER` | `-1` | One or more pointer arguments (`bid_prices`, `ask_prices`, `spreads`, `mid_prices`) are `NULL`. |
| `PM_STATUS_INVALID_COUNT` | `STATUS_INVALID_COUNT` | `-2` | `element_count <= 0` or exceeds `SIZE_MAX / sizeof(float)`. |
| `PM_STATUS_NON_FINITE_PRICE` | `STATUS_NON_FINITE_PRICE` | `-3` | At least one bid or ask value is `NaN`, `+Inf`, or `-Inf`. |
| `PM_STATUS_INVALID_PRICE` | `STATUS_INVALID_PRICE` | `-4` | At least one observation has `bid <= 0.0f`, `ask <= 0.0f`, or `ask < bid`. |
| `PM_STATUS_OVERLAPPING_BUFFERS` | `STATUS_OVERLAPPING_BUFFERS` | `-5` | An output buffer (`spreads` or `mid_prices`) overlaps an input buffer or the other output buffer. |

---

## 8. Java FFM API Explanations

Java 25's **Foreign Function & Memory (FFM) API** (`java.lang.foreign`) replaces JNI with pure-Java native interoperation:

- **`Arena`:** Controls the lifetime of native memory allocations and library symbol lookups. Closing an `Arena` deterministically invalidates its associated segments.
- **`MemorySegment`:** Represents a contiguous region of memory (off-heap native memory, or a zero-length address handle for a native function symbol) with bounds and lifetime checks.
- **`SymbolLookup`:** Resolves exported C function addresses inside a dynamically loaded native library (`SymbolLookup.libraryLookup(...)`).
- **`Linker`:** `Linker.nativeLinker()` provides access to the host platform's native C calling convention (Windows x64 ABI on Windows 11).
- **`FunctionDescriptor`:** Describes a C function's return layout and parameter layouts so the `Linker` can generate a matching downcall stub.
- **`MethodHandle`:** A strongly typed, JVM-optimizable handle returned by `Linker.downcallHandle(...)` and invoked via `invokeExact(...)` without JNI wrapper C files.

> **Restricted Operations in JDK 25:** `SymbolLookup.libraryLookup(...)` and `Linker.downcallHandle(...)` are *restricted methods* in Java 25. At compile time with `-Xlint:all`, `javac` emits `[restricted]` notices. At runtime, you must pass `--enable-native-access=ALL-UNNAMED` (or your module name) to `java`.

---

## 9. `FunctionDescriptor` and `MethodHandle` Mapping

In `NativeBindings.java`:

| C Parameter / Return | C Type | Java FFM `ValueLayout` | Java `MethodHandle` Type |
|---|---|---|---|
| Return status | `int32_t` | `ValueLayout.JAVA_INT` | `int` |
| `bid_prices` | `const float*` | `ValueLayout.ADDRESS` | `MemorySegment` |
| `ask_prices` | `const float*` | `ValueLayout.ADDRESS` | `MemorySegment` |
| `spreads` | `float*` | `ValueLayout.ADDRESS` | `MemorySegment` |
| `mid_prices` | `float*` | `ValueLayout.ADDRESS` | `MemorySegment` |
| `element_count` | `int64_t` | `ValueLayout.JAVA_LONG` | `long` |

Descriptor definition:

```java
public static final FunctionDescriptor MARKET_METRICS_DESCRIPTOR = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.ADDRESS,
        ValueLayout.ADDRESS,
        ValueLayout.ADDRESS,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
);
```

Because `MethodHandle.invokeExact(...)` enforces exact static call-site types, the invocation explicitly passes `(MemorySegment, MemorySegment, MemorySegment, MemorySegment, long)` and casts the return value to `(int)`.

---

## 10. DLL Compilation Instructions Using MSVC

Open **x64 Native Tools Command Prompt for VS 2022** (or initialize MSVC x64 via `vcvars64.bat`) and compile into a temporary directory outside the repository (`%TEMP%\panama_m3_permanent_tests`) so generated binaries never enter Git:

```bat
call "C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools\VC\Auxiliary\Build\vcvars64.bat"
mkdir "%TEMP%\panama_m3_permanent_tests\native"

cl /nologo /W4 /WX /O2 /LD ^
  /I"C:\Development Projects\PanamaMatrix\NativeCIntegration\native\include" ^
  "C:\Development Projects\PanamaMatrix\NativeCIntegration\native\src\panama_native.c" ^
  /Fo"%TEMP%\panama_m3_permanent_tests\native\panama_native.obj" ^
  /Fe"%TEMP%\panama_m3_permanent_tests\native\panama_native.dll" ^
  /link /IMPLIB:"%TEMP%\panama_m3_permanent_tests\native\panama_native.lib"
```

Verify the exported DLL symbol and x64 machine header with `DUMPBIN`:

```bat
dumpbin /HEADERS "%TEMP%\panama_m3_permanent_tests\native\panama_native.dll" | findstr /C:"machine"
dumpbin /EXPORTS "%TEMP%\panama_m3_permanent_tests\native\panama_native.dll"
```

Expected header: `8664 machine (x64)`. Expected export: `pm_calculate_market_metrics` (ordinal `1`, unmangled C name).

---

## 11. Java Compilation and Execution Instructions

### Compile Production and Test Classes with JDK 25

Compile all three Module 3 production classes together with the permanent runtime test harness into a temporary output directory outside the repository:

```powershell
$out = Join-Path $env:TEMP "panama_m3_permanent_tests\classes"
New-Item -ItemType Directory -Force -Path $out | Out-Null

javac -d $out `
  "NativeCIntegration\src\main\java\nativeintegration\NativeLibrary.java" `
  "NativeCIntegration\src\main\java\nativeintegration\NativeBindings.java" `
  "NativeCIntegration\src\main\java\nativeintegration\NativeMathService.java" `
  "NativeCIntegration\src\test\java\nativeintegration\NativeIntegrationRuntimeTest.java"
```

To inspect restricted FFM notices and lint diagnostics explicitly:

```powershell
javac -Xlint:all -d $out `
  "NativeCIntegration\src\main\java\nativeintegration\NativeLibrary.java" `
  "NativeCIntegration\src\main\java\nativeintegration\NativeBindings.java" `
  "NativeCIntegration\src\main\java\nativeintegration\NativeMathService.java" `
  "NativeCIntegration\src\test\java\nativeintegration\NativeIntegrationRuntimeTest.java"
```

### Execute the Permanent Runtime Test Suite

Pass `--enable-native-access=ALL-UNNAMED` and provide the **absolute** path to the compiled `panama_native.dll` as the single command-line argument:

```powershell
$out = Join-Path $env:TEMP "panama_m3_permanent_tests\classes"
$dll = Join-Path $env:TEMP "panama_m3_permanent_tests\native\panama_native.dll"

java --enable-native-access=ALL-UNNAMED -cp $out `
  nativeintegration.NativeIntegrationRuntimeTest $dll
```

---

## 12. DLL Loading Instructions

`NativeLibrary` supports two loading modes:

1. **Explicit `Path` (recommended for local builds and tests):**
   ```java
   Path dllPath = Path.of(System.getenv("TEMP"), "panama_m3_permanent_tests", "native", "panama_native.dll");
   try (NativeLibrary library = new NativeLibrary(dllPath)) {
       NativeBindings bindings = new NativeBindings(library);
       NativeMathService mathService = new NativeMathService(bindings);
       // Use mathService with caller-owned MemorySegments...
   }
   ```
   `NativeLibrary(Path)` normalizes the path, verifies the file exists as a regular file, and loads it via `SymbolLookup.libraryLookup(Path, Arena)`.

2. **Platform Library Name:**
   ```java
   try (NativeLibrary library = new NativeLibrary("panama_native")) {
       ...
   }
   ```
   Requires `panama_native.dll` to reside on Windows `PATH` or `-Djava.library.path=...`.

---

## 13. Arena Ownership and Memory Lifecycle

Strict ownership isolation is a core safety invariant across Module 1 and Module 3:

- **Module 1 Backing `Arena` (`OffHeapMemoryAllocation` / Caller Storage):**
  - Module 1 owns its original `Arena` and backing memory. Currently, `OffHeapMemoryAllocation` creates it with `Arena.ofConfined()`.
  - The caller must keep Module 1's backing arena alive for the complete synchronous `process(...)` call.
  - Because the arena is confined, `MarketDataBatchProcessor.process(...)` must execute on that arena's owner thread.
  - Module 3 **never** closes, frees, or mutates Module 1's `Arena` or input segments.
- **`NativeLibrary` Arena:** `NativeLibrary` owns a private `Arena.ofShared()` solely for the loaded DLL (`SymbolLookup`) and resolved symbol addresses, and `close()` releases only that arena (idempotently via `AtomicBoolean`). Callers—not `MarketDataBatchProcessor`—own `NativeLibrary` and `NativeMathService` lifetimes and must keep `NativeLibrary` open until all native calls finish.
- **Processor Output `Arena` & `BatchResult`:**
  - For each processed batch, `MarketDataBatchProcessor` creates a **separate** `Arena.ofConfined()` for the `spreads` and `midPrices` output buffers (and closes it immediately if validation or the native call throws).
  - The returned `MarketDataBatchProcessor.BatchResult` owns those output buffers and exposes read-only views. Callers must read it on the processing thread and close it when finished (e.g., via try-with-resources).
  - After `BatchResult.close()`, its output segments are invalid and access throws `IllegalStateException`. Closing `BatchResult` never closes Module 1 memory.
- **Synchronous Execution & Circular-Buffer Caveat:**
  - Processing is synchronous, and `pm_calculate_market_metrics` does not retain input or output pointers after returning.
  - `OffHeapFloatStorage` uses a circular buffer that can overwrite old observations once capacity is reached. Read-only `MarketDataBatch` views prevent writes *through the view*, not overwrites by the storage owner. **Concurrent writes to the same `OffHeapFloatStorage` during batch processing are not currently supported by the integration contract.**

---

## 14. Module 1 Integration & Data Format

### Integration Boundary

`MarketDataBatchProcessor` is the implemented Module 3 adapter for Module 1's `storage.numeric.MarketDataBatch` API. It consumes `batch.bidPrices()`, `batch.askPrices()`, and `batch.elementCount()` directly, delegating validation and execution to `NativeMathService` with zero hardcoded offsets into Module 1's internal storage and no heap-array copying.

This adapter is currently **independently callable and tested**; it has **not** yet been wired into Module 1's production `app.PricingEngine` execution flow (`OffHeapEngine/src/main/java/app/PricingEngine.java`).

### Structure of Arrays (SoA) Data Format

`OffHeapFloatStorage` splits each backing native allocation into five contiguous, typed off-heap regions, one for each field. Each observation occupies 32 bytes across these regions:

| Field | Data type | Size per observation |
|---|---|---:|
| Timestamp | long | 8 bytes |
| Bid | float | 4 bytes |
| Ask | float | 4 bytes |
| Bid quantity | long | 8 bytes |
| Ask quantity | long | 8 bytes |
| Total | | 32 bytes |

The current native C calculation (`pm_calculate_market_metrics`) consumes **only `bid` and `ask` prices**. Timestamps, bid quantities, and ask quantities are stored in Module 1 and exposed on `MarketDataBatch`, but are not currently passed to the C library.

### Calculation Formulas

- **Spread** = Ask - Bid
- **Mid-price** = Bid + (Spread / 2)

(Computed in single-precision `float` arithmetic in `panama_native.c`: `spread = ask - bid;` and `mid_prices[i] = bid + (spread / 2.0f);`.)

---

## 15. Input and Output Buffer Requirements

Every call to `NativeMathService.calculateMarketMetrics(...)` enforces:

1. **Positive Count:** `elementCount > 0`, and `elementCount * 4` must fit within signed 64-bit `long` (and C `size_t`).
2. **Native Segments Only:** All four segments must satisfy `segment.isNative() == true` (heap-backed segments are rejected).
3. **Live Scopes:** All four segments must have `segment.scope().isAlive() == true`.
4. **Minimum Capacity:** Each segment must have `byteSize() >= elementCount * Float.BYTES`.
5. **Writable Outputs:** `spreads` and `midPrices` must have `isReadOnly() == false`.
6. **Non-Overlapping Regions:** Neither `spreads` nor `midPrices` may overlap `bidPrices`, `askPrices`, or each other over the active `[address, address + elementCount * 4)` byte range.
7. **Valid Market Data (Enforced in C before writing):**
   - All `bid` and `ask` floats must be finite (`!NaN`, `!Infinity`).
   - `bid > 0.0f`, `ask > 0.0f`, and `ask >= bid`.

---

## 16. Error Handling

| Failure Condition | Layer Detected | Java Exception / C Status |
|---|---|---|
| Missing DLL file at `Path` | `NativeLibrary` | `IllegalArgumentException` |
| DLL load failure or missing symbol | `NativeLibrary` | `IllegalStateException` |
| Calling `NativeLibrary` / `NativeBindings` after `close()` | `NativeLibrary` / `NativeBindings` | `IllegalStateException` |
| `null` segment or dependency | All Java classes | `NullPointerException` |
| Non-positive `elementCount` or size overflow | `NativeMathService` / C | `IllegalArgumentException` (`PM_STATUS_INVALID_COUNT = -2`) |
| Heap-backed, undersized, or read-only output segment | `NativeMathService` | `IllegalArgumentException` |
| Closed segment scope or closed `BatchResult` | `NativeMathService` / `BatchResult` | `IllegalStateException` |
| Overlapping input/output or output/output buffers | `NativeMathService` / C | `IllegalArgumentException` (`PM_STATUS_OVERLAPPING_BUFFERS = -5`) |
| `NaN` or `Infinity` in bid/ask | C (`panama_native.c`) | `IllegalArgumentException` (`PM_STATUS_NON_FINITE_PRICE = -3`) |
| `bid <= 0`, `ask <= 0`, or `ask < bid` | C (`panama_native.c`) | `IllegalArgumentException` (`PM_STATUS_INVALID_PRICE = -4`) |
| Unexpected downcall `Throwable` | `NativeBindings` | `IllegalStateException` (or rethrows `Error`) |

---

## 17. Permanent Runtime Test Harness & Testing Strategy

### Permanent Test Class & Location
- **Class:** `nativeintegration.NativeIntegrationRuntimeTest`
- **Source File:** [NativeIntegrationRuntimeTest.java](src/test/java/nativeintegration/NativeIntegrationRuntimeTest.java)

### Why a Standalone Java Test Runner Is Used
`NativeCIntegration` intentionally has no Maven/Gradle build configuration or third-party test framework dependencies (such as JUnit). Implementing `NativeIntegrationRuntimeTest` as a standalone `public static void main(String[] args)` test driver using only standard Java 25 APIs (`java.lang.foreign.*`, `java.nio.file.*`) keeps the test suite permanently repeatable across future C or Java changes without introducing external dependencies, build plugins, or permanent build scripts.

### Required Environment
- **OS:** Windows 11 x64 (64-bit)
- **Java:** Oracle JDK 25.0.5.1 LTS (`amd64`)
- **C Compiler:** MSVC 19.44.35221 (x64) via Visual Studio 2022 BuildTools (`vcvars64.bat`)
- **Windows SDK:** `10.0.26100.0`

### Temporary Build-Artifact Locations
Build and test outputs are generated outside the Git repository under `%TEMP%`, separated by verification run:
- **Standalone Module 3 runtime tests:**
  - `%TEMP%\panama_m3_permanent_tests\native\` — compiled `panama_native.dll`, `panama_native.obj`, `panama_native.lib`, `panama_native.exp`.
  - `%TEMP%\panama_m3_permanent_tests\classes\` — compiled `.class` files for standalone Module 3 runtime tests.
- **Combined Module 1 / Module 3 integration tests (latest combined execution):**
  - `%TEMP%\panama_m1_m3_integration\native\` — compiled `panama_native.dll` (and MSVC build artifacts) used in the latest combined integration execution.
  - `%TEMP%\panama_m1_m3_integration\classes\` — compiled `.class` files for combined Module 1 / Module 3 integration tests.

Never place `.dll` or `.class` artifacts inside the repository. Temporary outputs remain under `%TEMP%` and should be manually removed after testing when no longer needed:

```powershell
Remove-Item -Recurse -Force "$env:TEMP\panama_m3_permanent_tests", "$env:TEMP\panama_m1_m3_integration"
```

### Build, Compile, and Run Commands
1. **Build the native DLL (MSVC x64):**
   ```bat
   call "C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools\VC\Auxiliary\Build\vcvars64.bat"
   mkdir "%TEMP%\panama_m3_permanent_tests\native"
   cl /nologo /W4 /WX /O2 /LD ^
     /I"C:\Development Projects\PanamaMatrix\NativeCIntegration\native\include" ^
     "C:\Development Projects\PanamaMatrix\NativeCIntegration\native\src\panama_native.c" ^
     /Fo"%TEMP%\panama_m3_permanent_tests\native\panama_native.obj" ^
     /Fe"%TEMP%\panama_m3_permanent_tests\native\panama_native.dll" ^
     /link /IMPLIB:"%TEMP%\panama_m3_permanent_tests\native\panama_native.lib"
   ```
2. **Compile production and test classes (`javac`):**
   ```powershell
   $out = Join-Path $env:TEMP "panama_m3_permanent_tests\classes"
   New-Item -ItemType Directory -Force -Path $out | Out-Null
   javac -d $out `
     "NativeCIntegration\src\main\java\nativeintegration\NativeLibrary.java" `
     "NativeCIntegration\src\main\java\nativeintegration\NativeBindings.java" `
     "NativeCIntegration\src\main\java\nativeintegration\NativeMathService.java" `
     "NativeCIntegration\src\test\java\nativeintegration\NativeIntegrationRuntimeTest.java"
   ```
3. **Run the runtime test suite (`java`):**
   ```powershell
   $out = Join-Path $env:TEMP "panama_m3_permanent_tests\classes"
   $dll = Join-Path $env:TEMP "panama_m3_permanent_tests\native\panama_native.dll"
   java --enable-native-access=ALL-UNNAMED -cp $out nativeintegration.NativeIntegrationRuntimeTest $dll
   ```

### Included Test Scenarios (14 Total: 1 Positive + 13 Negative)

#### Positive End-to-End Test (1)
- **Positive: End-to-end native market metrics calculation**
  - Loads `panama_native.dll` via `NativeLibrary`, creates `NativeBindings` and `NativeMathService`, and invokes `calculateMarketMetrics` over native off-heap buffers.
  - **Bid inputs:** `[100.0f, 101.5f, 50.0f, 2450.0f]`
  - **Ask inputs:** `[101.0f, 103.0f, 51.0f, 2450.5f]`
  - **Expected spreads:** `[1.0f, 1.5f, 1.0f, 0.5f]`
  - **Expected mid-prices:** `[100.5f, 102.25f, 50.5f, 2450.25f]`
  - Reads outputs from native `MemorySegment`s, validates within `1e-6f` tolerance, prints actual arrays, and verifies input buffers remain unchanged.

#### Negative Validation & Memory Lifecycle Tests (13)

| # | Scenario | Expected Behavior / Exception |
|---:|---|---|
| 1 | Zero element count (`0L`) | `IllegalArgumentException` |
| 2 | Negative element count (`-4L`) | `IllegalArgumentException` |
| 3 | Undersized bid buffer | `IllegalArgumentException` |
| 4 | Undersized ask buffer | `IllegalArgumentException` |
| 5 | Undersized output buffer (`spreads` and `midPrices`) | `IllegalArgumentException` |
| 6 | Read-only output buffer (`asReadOnly()`) | `IllegalArgumentException` |
| 7 | Heap-backed input `MemorySegment` (`MemorySegment.ofArray(...)`) | `IllegalArgumentException` |
| 8 | Released input `MemorySegment` (closed `Arena`) | `IllegalStateException` |
| 9 | Overlapping input and output buffers (sliced from one parent `MemorySegment`) | `IllegalArgumentException` |
| 10 | `NaN` market data | `IllegalArgumentException` (native status `-3`) |
| 11 | Ask price lower than bid | `IllegalArgumentException` (native status `-4`) |
| 12 | Invalid data in a later input element (`ask < bid` at index 3) | `IllegalArgumentException` (native status `-4`), pre-filled sentinel values in both output buffers completely unchanged, caller `Arena`s remain alive |
| 13 | Calculation after `NativeLibrary.close()` | `IllegalStateException`, caller-owned input and output `Arena`s remain alive |

### Expected Test Summary Output
When all 14 checks pass, the harness prints `[PASS]` for each test, prints the computed `spreads` and `mid-prices`, exits with code `0`, and outputs:

```text
  Actual spreads:    [1.0, 1.5, 1.0, 0.5]
  Actual mid-prices: [100.5, 102.25, 50.5, 2450.25]
...
=== Test Summary ===
Total tests:  14
Passed tests: 14
Failed tests: 0
Overall result: SUCCESS
```

### How to Interpret Test Failures
- **CLI / startup errors (exit code `1` before tests run):** Missing argument, non-absolute DLL path, or missing DLL file prints `ERROR: ...` to `stderr`. Verify the DLL was built and an absolute path was passed.
- **Individual test failure (`[FAIL] <testName> -> <reason>`):**
  - `expected <Exception> but nothing was thrown` or `caught <OtherException>`: Validation or status mapping in `NativeMathService`, `NativeBindings`, `NativeLibrary`, or `panama_native.c` regressed.
  - `expected message containing 'status -3' / 'status -4'`: C-level validation did not return the expected `PM_STATUS_*` code or `NativeMathService.interpretStatus` changed.
  - `mismatch: expected ... but got ...`: Native calculation output, float precision, input immutability, or sentinel preservation failed.
  - `Arena must remain alive`: Memory ownership boundary was violated.
- **Summary on failure:** Prints `Failed tests: <N>`, lists each failing test name under `Failed test names:`, prints `Overall result: FAILURE`, and exits with code `1`.

### Module 1 / Module 3 Standalone Integration Test

- **Class:** `nativeintegration.MarketDataBatchIntegrationTest`
- **Source File:** [NativeCIntegration/src/test/java/nativeintegration/MarketDataBatchIntegrationTest.java](src/test/java/nativeintegration/MarketDataBatchIntegrationTest.java)

This standalone Java 25 test runner uses no Maven/Gradle dependency or third-party test framework. It allocates a four-observation confined native segment (`4 * 32 = 128` bytes, 64-byte aligned), inserts six observations into `OffHeapFloatStorage` to exercise the circular-buffer wraparound (overwriting sequences `0` and `1`, retaining `2..5`), reads two separate contiguous `MarketDataBatch` views across the wrap boundary (`2..3` and `4..5`), and processes both through `MarketDataBatchProcessor` and the compiled `panama_native.dll`. It verifies sequence metadata, spread and mid-price values, native read-only output views, unchanged input bid and ask values, and that accessing output segments after `BatchResult.close()` throws `IllegalStateException`.

Build the C DLL into `%TEMP%\panama_m1_m3_integration\native\panama_native.dll` (using the MSVC flags from Section 10), then compile and execute both test suites from the repository root:

```powershell
$root = (Get-Location).Path
$out = Join-Path $env:TEMP "panama_m1_m3_integration\classes"
$dll = Join-Path $env:TEMP "panama_m1_m3_integration\native\panama_native.dll"
New-Item -ItemType Directory -Force -Path $out | Out-Null

javac -Xlint:all -d $out `
  "OffHeapEngine\src\main\java\Exception\InvalidMarketDataException.java" `
  "OffHeapEngine\src\main\java\Exception\MemoryNotAllocatedException.java" `
  "OffHeapEngine\src\main\java\storage\numeric\StoredMarketData.java" `
  "OffHeapEngine\src\main\java\storage\numeric\MarketDataBatch.java" `
  "OffHeapEngine\src\main\java\storage\numeric\OffHeapFloatStorage.java" `
  "NativeCIntegration\src\main\java\nativeintegration\NativeLibrary.java" `
  "NativeCIntegration\src\main\java\nativeintegration\NativeBindings.java" `
  "NativeCIntegration\src\main\java\nativeintegration\NativeMathService.java" `
  "NativeCIntegration\src\main\java\nativeintegration\MarketDataBatchProcessor.java" `
  "NativeCIntegration\src\test\java\nativeintegration\NativeIntegrationRuntimeTest.java" `
  "NativeCIntegration\src\test\java\nativeintegration\MarketDataBatchIntegrationTest.java"

if ($LASTEXITCODE -ne 0) { throw "Java compilation failed." }
if (-not (Test-Path $dll)) { throw "Native DLL not found: $dll. Build it into %TEMP%\panama_m1_m3_integration\native using Section 10 flags first." }

java --enable-native-access=ALL-UNNAMED -cp $out `
  nativeintegration.NativeIntegrationRuntimeTest $dll
if ($LASTEXITCODE -ne 0) { throw "Module 3 runtime tests failed." }

java --enable-native-access=ALL-UNNAMED -cp $out `
  nativeintegration.MarketDataBatchIntegrationTest $dll
if ($LASTEXITCODE -ne 0) { throw "Module 1 / Module 3 integration test failed." }
```

Temporary build output remains under `%TEMP%` (excluded from Git) and should be manually removed after testing.

*Future testing and engineering work (production wiring, concurrency safety, benchmarking, larger workloads, and optional standalone C unit tests) are consolidated in Section 20.*

---

## 18. Performance Benchmarking Plan

*(Planned — to be implemented after Module 1 `MarketDataBatch` integration is finalized)*

- **Tooling:** JMH (Java Microbenchmark Harness) running on Oracle JDK 25 with `--enable-native-access=ALL-UNNAMED`.
- **Workloads:** Batch sizes of `1,000`, `10,000`, `100,000`, and `1,000,000` observations.
- **Comparisons:**
  1. Pure Java scalar loop over `MemorySegment`.
  2. Pure Java Vector API (SIMD) baseline (optional comparison).
  3. Module 3 FFM downcall to MSVC `/O2` compiled `panama_native.dll`.
- **Metrics:** Throughput (observations/sec), per-batch latency (ns/op, p50/p99), FFM call overhead crossover point, and GC allocation rate (target: `0 B/op` during steady-state batch calls).

---

## 19. Current Implementation Status

### Implemented Files
- `panama_native.h` and `panama_native.c`: `pm_calculate_market_metrics` with strict two-pass validation, documented status codes, and `__declspec(dllexport)` / `__cdecl` export.
- `NativeLibrary.java`, `NativeBindings.java`, and `NativeMathService.java`: Java 25 FFM API integration (`SymbolLookup`, `Linker`, `FunctionDescriptor`, `MethodHandle.invokeExact`, `MemorySegment`, `Arena`).
- `MarketDataBatchProcessor.java` (including inner class `BatchResult`): Module 1 `MarketDataBatch` adapter connecting read-only off-heap bid/ask views to `NativeMathService` with an isolated confined output `Arena`.
- `NativeIntegrationRuntimeTest.java`: Permanent standalone Java 25 FFM runtime test harness stored under `NativeCIntegration/src/test/java/nativeintegration/`.
- `NativeCIntegration/src/test/java/nativeintegration/MarketDataBatchIntegrationTest.java`: Standalone Module 1 → Module 3 integration test exercising two contiguous batches across a circular-buffer wraparound against the compiled DLL.

### Scope Distinction: Executed Tests vs. Future Work
1. **Standalone Module 3 runtime tests (`NativeIntegrationRuntimeTest.java`):** 14 scenarios executed against a freshly compiled `panama_native.dll` — **14 passed, 0 failed**.
2. **Module 1–Module 3 integration test (`NativeCIntegration/src/test/java/nativeintegration/MarketDataBatchIntegrationTest.java`):** Executed against `OffHeapFloatStorage`, `MarketDataBatch`, `MarketDataBatchProcessor`, and `panama_native.dll` — **passed** (processes two contiguous batches across a circular-buffer wraparound, confirms input bid and ask values remain unchanged, and verifies output segments become inaccessible after `BatchResult.close()`).
3. **Production execution wiring (NOT yet implemented):** `MarketDataBatchProcessor` is independently callable and tested; it has **not** yet been wired into Module 1's production `app.PricingEngine` execution flow.

### Verified Build & Runtime Execution Results

The standalone Module 3 runtime verification and the latest combined Module 1–Module 3 integration verification used separate temporary directories under `%TEMP%`:
- **Standalone Module 3 runtime test build:** `%TEMP%\panama_m3_permanent_tests\native\panama_native.dll` (classes under `%TEMP%\panama_m3_permanent_tests\classes\`).
- **Latest combined Module 1–Module 3 integration test build:** `%TEMP%\panama_m1_m3_integration\native\panama_native.dll` (classes under `%TEMP%\panama_m1_m3_integration\classes\`).

Temporary outputs remain under `%TEMP%` (outside the Git repository) and should be manually removed after testing using the cleanup command in Section 17.

#### Verified Environment
- **OS:** Windows 11 x64 (64-bit)
- **Java:** Oracle JDK 25.0.5.1 LTS (`build 25.0.5.1+4-LTS-20`, `amd64`)
- **C Compiler:** MSVC 19.44.35221 for x64
- **Windows SDK:** `10.0.26100.0`
- **Native Library:** `panama_native.dll` (x64 / `8664 machine (x64)`)

#### Build & Export Verification
- **C Compilation (`/nologo /W4 /WX /O2 /LD`):** Exit code `0`, zero warnings and zero errors.
- **DLL Export Verification (`DUMPBIN`):** Confirmed x64 machine header (`8664 machine (x64)`) and unmangled exported symbol `pm_calculate_market_metrics` (ordinal `1`).
- **Java Compilation (`javac`):** All three core Module 3 production classes and `NativeIntegrationRuntimeTest.java` compiled together with exit code `0` (`javac -Xlint:all` produced zero warnings in `NativeIntegrationRuntimeTest.java` and only the 3 expected `[restricted]` FFM notices in `NativeLibrary.java` and `NativeBindings.java`).

#### Executed Runtime Verification
- **Module 3 Runtime Tests (`NativeIntegrationRuntimeTest` — `14 passed, 0 failed`):**
  - **Positive (`1 / 1 Passed`):** Loaded `panama_native.dll` through `NativeLibrary` / `NativeBindings` / `NativeMathService`, printed actual spreads `[1.0, 1.5, 1.0, 0.5]` and actual mid-prices `[100.5, 102.25, 50.5, 2450.25]`, matched expected values within `1e-6f`, and verified input buffers remained unchanged.
  - **Negative (`13 / 13 Passed`):** Verified all 13 negative validation and memory-lifecycle scenarios (zero count, negative count, undersized bid/ask/output buffers, read-only output buffer, heap-backed input segment, released input segment, overlapping input/output buffers, `NaN` price status `-3`, `ask < bid` status `-4`, invalid later element preserving sentinel outputs and caller `Arena`s, and calculation after `NativeLibrary.close()` preserving caller `Arena`s).
  - **Overall Result:** `Total tests: 14`, `Passed tests: 14`, `Failed tests: 0`, `Overall result: SUCCESS` (exit code `0`).
- **Module 1–Module 3 Integration Test (`MarketDataBatchIntegrationTest` — `PASS`):**
  - Processed two contiguous batches across a circular-buffer wraparound (sequences `2..3` and `4..5` after inserting 6 observations into a 4-slot ring).
  - Confirmed calculated spread and mid-price outputs, native read-only output views, unchanged input bid and ask values, and `IllegalStateException` on output access after `BatchResult.close()`.

### Not Yet Implemented / Future Work
See Section 20 for the consolidated list of pending work (including `app.PricingEngine` wiring, concurrency safety, benchmarking, larger workload testing, and optional standalone C unit tests).

---

## 20. Pending Work, Future Improvements & Engineering Considerations

### Remaining Tasks
- **Production wiring into `app.PricingEngine`:** Connect `OffHeapMemoryAllocation` → `OffHeapFloatStorage` → `MarketDataBatch` → `MarketDataBatchProcessor` inside Module 1's production entry point once approved.
- **Concurrency safety:** Define synchronization or snapshot/arena coordination before allowing concurrent writes to `OffHeapFloatStorage` during batch processing, and coordinate `NativeLibrary` closure with concurrent downcall invocations.
- **Performance benchmarking:** Run JMH benchmarks comparing FFM native calls against pure Java baselines across batch sizes defined in Section 18.
- **Larger workload testing:** Validate behavior and throughput on realistic high-volume batches beyond the 4-slot wraparound integration test.
- **Float pointer alignment validation:** Validate 4-byte alignment of `float` `MemorySegment` addresses before crossing the native boundary.
- **Optional standalone C unit tests:** Add direct C-level tests for `NULL` pointers (`-1`) and `SIZE_MAX` count bounds if needed.

### Additional Engineering Notes
- Input-input buffer overlap is currently permitted for read-only `bidPrices`/`askPrices` buffers.
- Evaluate additional native quantitative kernels (e.g., VWAP, order-book imbalance, rolling statistics) using the same SoA `MemorySegment` pattern.
- Investigate MSVC auto-vectorization (`/Qvec-report:2`) and AVX2/SIMD tuning for large batches once JMH benchmarks establish baselines.
- Add build automation only when approved alongside project build structure decisions.

---

## 21. Change Log

| Date | Author / Branch | Summary |
|---|---|---|
| 2026-12-17 | `intern-arman` | Initial Module 3 scaffold: added `panama_native.h`, `panama_native.c`, `NativeLibrary.java`, `NativeBindings.java`, `NativeMathService.java`, and `README.md`. Verified MSVC x64 DLL build, `DUMPBIN` export, and JDK 25 compilation. |
| 2026-12-17 | `intern-arman` | Updated `README.md` (Sections 17, 19, 20, 21) to document manually executed temporary x64 runtime verification (`14 passed, 0 failed`) and future engineering considerations. |
| 2026-12-18 | `intern-arman` | Added permanent standalone Java 25 FFM runtime test harness `NativeIntegrationRuntimeTest.java` (1 positive + 13 negative tests) and updated `README.md` with build, compile, run, failure-interpretation, and verification details (`14 passed, 0 failed`). |
| 2026-12-21 | `c7c255f` (Md Arman Alam) | Added `MarketDataBatchProcessor.java` (with inner `BatchResult` class) and `MarketDataBatchIntegrationTest.java` integrating Module 1's `MarketDataBatch` with Module 3's native calculation service. |
| 2026-12-21 | Documentation update | Reorganized `NativeCIntegration/README.md` to document the full Module 1 → Module 3 architecture with a Mermaid flowchart, file responsibilities across both modules, rationale for FFM and zero-copy access, the 32-byte SoA data format and formulas, memory ownership/lifecycle rules, and verified test results without duplicating sections. |
