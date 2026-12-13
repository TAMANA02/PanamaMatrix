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
# PanamaMatrix – Off-Heap Quantitative Pricing Engine

**Domain:** Quantitative Finance and High-Performance Computing (HPC)  
**Project Track:** Project 2 from `PROJECT.pdf` (Advanced Java Engineering, Vol. IV)  
**Current Repository Status:** Initial project setup and documentation stage. Project documentation (`README.md`), ignore rules (`.gitignore`), and the architecture visual reference asset are in place; the root Maven build (`pom.xml`) and all application modules remain `Planned`.

---

## Table of Contents

- [1. Introduction](#1-introduction)
- [2. Project Objectives](#2-project-objectives)
- [3. Technology Stack](#3-technology-stack)
- [4. System Architecture](#4-system-architecture)
- [5. Four Core Engineering Modules](#5-four-core-engineering-modules)
- [6. Financial Algorithms](#6-financial-algorithms)
- [7. End-to-End Execution Workflow](#7-end-to-end-execution-workflow)
- [8. Project Structure](#8-project-structure)
- [9. Prerequisites and Setup](#9-prerequisites-and-setup)
- [10. Build and Execution](#10-build-and-execution)
- [11. Weekly Development Roadmap](#11-weekly-development-roadmap)
- [12. Performance Targets](#12-performance-targets)
- [13. GitHub Collaboration Workflow](#13-github-collaboration-workflow)
- [14. Team Responsibilities](#14-team-responsibilities)
- [15. Testing, Benchmarking and Validation](#15-testing-benchmarking-and-validation)
- [16. Known Risks and Pending Decisions](#16-known-risks-and-pending-decisions)
- [17. Documentation and References](#17-documentation-and-references)
- [18. Contribution and Project Status](#18-contribution-and-project-status)

---

## 1. Introduction

**PanamaMatrix** is an off-heap quantitative pricing engine written in modern Java. Its goal is to calculate option prices and risk sensitivities (**Greeks**) for a large portfolio of **100,000 derivatives** while keeping garbage collection overhead low and taking advantage of modern CPU hardware.

### What Problem Does It Solve?

In quantitative finance, risk engines run heavy mathematical workloads such as **Monte Carlo simulations** and **Black-Scholes** pricing across large portfolios. Standard Java applications store data as objects on the **JVM heap**, which creates three common bottlenecks at scale:

1. **Garbage Collection (GC) Pauses:** Allocating millions of short-lived financial objects or market-tick wrappers puts heavy pressure on the garbage collector, causing latency spikes.
2. **Memory Overhead and Cache Inefficiency:** Java object headers and scattered heap references waste RAM and reduce CPU cache locality compared to flat, contiguous primitive arrays.
3. **Limited Hardware Acceleration and Slow Native Interop:** Standard scalar Java loops do not directly guarantee wide **SIMD** (Single Instruction, Multiple Data) execution, and traditional **JNI** (Java Native Interface) requires boilerplate C wrapper code and adds call overhead.

### How PanamaMatrix Addresses These Challenges

- **Project Panama (Foreign Function & Memory API):** Allocates contiguous blocks of native RAM outside the JVM heap (`MemorySegment` managed by `Arena`)—including a required **2 GB off-heap allocation exercise**—so financial data does not burden the Garbage Collector. It also calls native C math libraries via `Linker` and `SymbolLookup` without JNI wrapper code.
- **Vector API (Incubator):** Expresses data-parallel mathematical loops (`FloatVector.SPECIES_256`) that the JIT compiler maps to 256-bit CPU SIMD instructions where supported.
- **LMAX Disruptor:** Ingests simulated stock ticks through a preallocated, lock-free Ring Buffer before copying tick fields into off-heap memory.
- **Generational ZGC:** Manages any remaining on-heap Java objects (CLI, configuration, Disruptor wrappers, and reports) with a sub-millisecond pause target.

> **Scope Note:** Throughout this README, **official requirements** from `PROJECT.pdf` and `Infotact_Solutions_Internship_Handbook.pdf` (original project documents maintained locally and not included in this repository) are separated from **proposed team conventions** and **items awaiting mentor or team confirmation**.

---

## 2. Project Objectives

Per `PROJECT.pdf` (Official Project Requirements), PanamaMatrix aims to:

- Process a portfolio of **100,000 derivatives** for real-time style risk calculation.
- Complete an off-heap allocation exercise reserving approximately **2 GB** of contiguous RAM outside the JVM heap using `MemorySegment` and `Arena`, verifying that `Arena.close()` deterministically releases associated native allocations without waiting for garbage collection (OS-reported memory usage may not decrease immediately).
- Implement a **Monte Carlo pricing simulation** using standard scalar Java arrays as a performance and correctness baseline.
- Implement **Black-Scholes** option pricing.
- Calculate required **financial Greeks** (see [Section 6](#6-financial-algorithms) for pending scope confirmation).
- Vectorize core mathematical loops using the **JDK Vector API** (`FloatVector.SPECIES_256`).
- Integrate external **native C math functions** through the **FFM API** (`Linker`, `SymbolLookup`, `FunctionDescriptor`) with no JNI wrapper code.
- Ingest mock stock ticks through an **LMAX Disruptor Ring Buffer** and write tick data into off-heap `MemorySegment` storage.
- Configure **Generational ZGC** for remaining on-heap objects.
- Provide a **command-line interface (CLI)** that triggers calculations and outputs formatted **latency and throughput reports**.

> **Important:** All latency, memory, and speedup numbers listed in this document are **project targets**, not guaranteed or measured results. None of the end-to-end benchmarks have been implemented or executed yet.

---

## 3. Technology Stack

| Technology | Role in PanamaMatrix | Status / Notes |
|---|---|---|
| **Java / JDK 25 LTS** | Officially finalized and mandatory compiler and runtime baseline for all four team members (`java.lang.foreign` finalized; Vector API incubating) | Mandatory team baseline (verify each contributor's local JDK 25 installation) |
| **Foreign Function & Memory (FFM) API** | Safe off-heap memory management and direct native C interop (`java.lang.foreign`) | Official requirement |
| **Arena** | Deterministic lifecycle scope for allocating and freeing native memory | Official requirement |
| **MemorySegment** | Bounds-checked view over contiguous off-heap (or heap) memory | Official requirement |
| **Linker API** | Creates Java `MethodHandle` downcalls to native C functions without JNI | Official requirement (requires `--enable-native-access=ALL-UNNAMED`) |
| **SymbolLookup** | Locates native C function symbols in loaded shared libraries | Official requirement |
| **Vector API** | Expresses explicit SIMD operations (`jdk.incubator.vector`, JEP 508 in JDK 25) | Official requirement; remains an incubating module in JDK 25 (`--add-modules jdk.incubator.vector`) |
| **FloatVector.SPECIES_256** | 256-bit vector shape representing **8 single-precision `float` lanes** per vector | Official requirement (hardware execution cycles depend on CPU microarchitecture and memory bandwidth, not a fixed 1-cycle guarantee) |
| **LMAX Disruptor** | Lock-free Ring Buffer with preallocated event slots for low-latency tick ingestion | Official requirement (`PROJECT.pdf` Week 3 / Key Modules) |
| **Generational ZGC** | Low-latency garbage collector for remaining on-heap JVM objects | Official requirement (in JDK 25, ZGC is exclusively generational via `-XX:+UseZGC`) |
| **Maven** | Build lifecycle, compiler flags, dependency management, and test execution | Root `pom.xml` pending |
| **JUnit** | Unit tests and numerical correctness checks (e.g., scalar vs. SIMD parity) | Proposed standard test framework (`pom.xml` dependency pending) |
| **JMH** | Microbenchmark harness for reliable scalar vs. SIMD vs. native throughput measurement | Proposed (optional, if adopted by the team) |
| **JDK Flight Recorder (JFR)** | Low-overhead runtime profiling for ZGC pauses, allocations, and CPU hotspots | Recommended JDK built-in diagnostic tool |

---

## 4. System Architecture

### Corrected High-Level Architecture (Mermaid)

```mermaid
flowchart LR
    subgraph OnHeap["JVM On-Heap Domain (Managed by Generational ZGC)"]
        Producer["Mock Market Data Producer (Generates synthetic stock ticks)"]
        RingBuffer["Disruptor Ring Buffer (Preallocated on-heap event slots)"]
        Consumer["Market Data Consumer (Reads consumed event fields)"]
        ScalarEngine["1. Scalar Java Baseline (Standard Java array Monte Carlo / Black-Scholes reference)"]
        Results["Pricing Results and Greeks (Prices, Delta, Gamma/Vega/Theta)"]
        CLI["CLI and Performance Report (Triggers runs and prints latency/throughput)"]
    end

    subgraph OffHeap["Native Off-Heap Domain (Explicitly Managed by Arena and MemorySegment - Outside ZGC)"]
        MemMgr["Off-Heap Memory Manager (Arena + MemorySegment contiguous float storage)"]
    end

    subgraph NativeC["External Native Shared Library (.dll / .so / .dylib)"]
        CFunctions["Native C Math Library (Compiled C routines / BLAS)"]
    end

    Producer -->|"Publish tick data into preallocated events"| RingBuffer
    RingBuffer -->|"Consume event batches"| Consumer
    Consumer -->|"Write raw float fields into MemorySegment"| MemMgr

    Producer -.->|"Same synthetic inputs for baseline comparison (Java arrays)"| ScalarEngine
    MemMgr -->|"Vector loads via FloatVector.SPECIES_256"| SimdEngine
    MemMgr -->|"Pass native base address (MemorySegment)"| LinkerBridge

    subgraph CalcEngine["Financial Calculation Engine (Three Distinct Execution Paths)"]
        ScalarEngine
        SimdEngine["2. SIMD Pricing Engine (Vector API accelerated Black-Scholes & Greeks)"]
        LinkerBridge["3. Native C Integration (Linker + SymbolLookup + FunctionDescriptor downcalls)"]
    end

    LinkerBridge -->|"FFM downcall (No JNI)"| CFunctions
    CFunctions -->|"Return native results / write output segment"| LinkerBridge

    ScalarEngine -->|"Baseline prices & timing"| Results
    SimdEngine -->|"Vectorized prices, Greeks & timing"| Results
    LinkerBridge -->|"Native-computed outputs & timing"| Results
    Results -->|"Aggregate metrics"| CLI
```

### Original Visual Reference (Not Authoritative)

> **Visual Reference Only:** The image below (`assets/architecture/panamamatrix-architecture-reference.webp`, copied from the local `Docs/ARCHITECTURE/Architecture.webp`) is included strictly as an **original visual reference** and is **not** the authoritative architecture. Treat the corrected Mermaid diagram above as the technical source of truth.

![Original PanamaMatrix architecture reference](assets/architecture/panamamatrix-architecture-reference.webp)

### Why the Three Calculation Paths Have Distinct Roles

The three calculation paths inside the Financial Calculation Engine are **not** interchangeable drop-in clones—each serves a specific engineering purpose in the project:

1. **Scalar Java Baseline:** Uses standard Java arrays (`float[]` / `double[]`) to implement the reference Monte Carlo / Black-Scholes formulas. It provides the correctness oracle and the baseline speed against which SIMD and native paths are measured.
2. **SIMD Pricing Engine:** Uses the JDK Vector API (`FloatVector.SPECIES_256`) loading contiguous primitive data from `MemorySegment` (or aligned vector arrays) to measure hardware-accelerated pure-Java speedups (4x–8x target).
3. **Native C Integration:** Uses Project Panama's `Linker` and `SymbolLookup` to invoke compiled C functions directly, passing off-heap `MemorySegment` addresses as native pointers without JNI.

### Separation Between Off-Heap Memory and Generational ZGC

- **Generational ZGC** only scans and collects **on-heap JVM objects** (CLI handlers, report DTOs, scalar baseline arrays, and Disruptor event wrappers).
- **Off-Heap `MemorySegment` allocations** live in native OS memory controlled strictly by **`Arena` scopes**. Closing an `Arena` (`Arena.close()`) deterministically releases associated native allocations without waiting for garbage collection (OS-reported memory usage may not decrease immediately if the native allocator retains freed pages for reuse). ZGC never scans, moves, or frees `Arena`-allocated off-heap segments.

### Comparison with Existing Reference Image (`panamamatrix-architecture-reference.webp`)

An initial architecture diagram (`Docs/ARCHITECTURE/Architecture.webp` locally, copied to [panamamatrix-architecture-reference.webp](assets/architecture/panamamatrix-architecture-reference.webp)) is kept as an original visual reference, **not** as the authoritative specification, because of three technical inaccuracies corrected in the Mermaid diagram above:

1. **Disruptor "Zero-Copy" label:** `Architecture.webp` labels the consumer step `Consume Batch (Zero-Copy)`. Standard LMAX Disruptor transfers preallocated Java event objects on the heap; writing those event fields into an off-heap `MemorySegment` involves copying field values into native memory rather than true zero-copy hardware DMA.
2. **Uniform "Direct Native Read" arrow:** `Architecture.webp` shows all three calculation paths reading off-heap memory identically. In `PROJECT.pdf`, the Week 1 scalar baseline is a standard Java array implementation, the SIMD engine vectorizes loads (`FloatVector`), and the native C path invokes external C libraries via `Linker` and `SymbolLookup` downcall handles.
3. **Dashed connector to ZGC:** `Architecture.webp` draws a dashed arrow from Off-Heap Native Memory to JVM Heap Memory (`Independent of native memory`), which can visually suggest a data flow. The Mermaid diagram above cleanly separates the On-Heap ZGC domain from the Off-Heap `Arena`/`MemorySegment` domain.

---

## 5. Four Core Engineering Modules

### Module 1 – Foreign Memory Manager (`java.lang.foreign`)

- **Responsibilities:** Allocates, aligns (e.g., 64-byte cache-line alignment), reads, writes, slices, and deterministically releases contiguous native memory blocks outside the JVM heap.
- **Key APIs:** `Arena` (`Arena.ofConfined()` for single-thread ownership; `Arena.ofShared()` when multiple threads such as Disruptor consumers and pricing workers access the segment concurrently), `MemorySegment`, and `ValueLayout.JAVA_FLOAT`.
- **Memory Safety:** Prevents use-after-free and out-of-bounds native crashes via spatial bounds checking and temporal scope checks on `Arena`.
- **Interfaces:** Exposes structured buffer slices (spot prices, strike prices, volatility, risk-free rate, time to maturity, and output prices/Greeks) to Module 2 (SIMD), Module 3 (Native C), and Module 4 (Disruptor Consumer).
- **Pending Decision:** Whether the integrated pipeline uses `Arena.ofConfined()` (single consumer/pricer thread) or `Arena.ofShared()` (multi-threaded ingestion and pricing).

### Module 2 – SIMD Math Engine (`jdk.incubator.vector`)

- **Responsibilities:** Executes data-parallel financial math across 8 `float` values per vector (`FloatVector.SPECIES_256` = 256 bits) to accelerate Black-Scholes option pricing and Greeks.
- **Key APIs:** `FloatVector`, `VectorSpecies<Float>` (`FloatVector.SPECIES_256`), `VectorMask<Float>` (for handling portfolio sizes or tail elements not divisible by 8), and `MemorySegment` vector loads/stores (`FloatVector.fromMemorySegment` / `intoMemorySegment`).
- **Comparison & Benchmarking:** Runs identical inputs against the scalar Java baseline to validate numerical equivalence (within floating-point tolerance) and quantify SIMD speedup.
- **Interfaces:** Consumes contiguous float buffers managed by Module 1 and outputs calculated option prices and Greeks to the reporting layer.

### Module 3 – Native C Integration (FFM Downcalls)

- **Responsibilities:** Dynamically loads a compiled native C shared library (e.g., custom C financial math routines or BLAS) and invokes C functions directly from Java with **zero JNI wrapper code**.
- **Key APIs:** `Linker.nativeLinker()`, `SymbolLookup` (`SymbolLookup.libraryLookup(...)` / `loaderLookup()`), `FunctionDescriptor`, and downcall `MethodHandle`s.
- **Memory Passing:** Passes off-heap `MemorySegment` instances (representing native pointers) and array lengths directly into C functions so C code reads/writes the same off-heap buffers without copying across the JVM heap boundary.
- **Interfaces:** Receives off-heap `MemorySegment` descriptors from Module 1 and returns computed results or error codes to the Calculation Engine orchestrator.
- **Pending Decision:** Choice of native library (custom lightweight C math library vs. external BLAS distribution).

### Module 4 – Low-Latency Disruptor Integration (`com.lmax.disruptor`)

- **Responsibilities:** Simulates a high-frequency market-data stream (mock stock ticks) and decouples tick generation from pricing calculations using a lock-free Ring Buffer.
- **Core Components:**
  - **Mock Stock Tick Producer:** Generates synthetic price/volatility tick updates.
  - **Preallocated Event Entries:** Fixed-size Ring Buffer event objects allocated once at startup to minimize runtime GC allocation.
  - **Ring Buffer & EventHandler Consumer:** Consumer drains published events in batches and writes updated primitive `float` fields directly into preallocated off-heap `MemorySegment` buffers in Module 1.
- **Interfaces:** Receives ticks from the simulation driver, writes market state into Module 1's `MemorySegment` buffers, and signals or feeds the pricing engine.

---

## 6. Financial Algorithms

### Monte Carlo Simulation (Baseline & Portfolio Pricing)

Simulates multiple random price paths for an underlying asset (typically using Geometric Brownian Motion) to estimate expected option payoffs discounted back to present value. In Week 1, a **standard scalar Java array** Monte Carlo simulation establishes the reference baseline for accuracy and timing.

### Black-Scholes Option Pricing

Closed-form analytical pricing model for European call and put options given:
- $S$: Current underlying asset price
- $K$: Strike price
- $T$: Time to expiration (in years)
- $r$: Risk-free interest rate
- $\sigma$: Volatility

### Option Greeks (Risk Sensitivities)

| Greek | Financial Meaning | Status in `PROJECT.pdf` |
|---|---|---|
| **Delta ($\Delta$)** | Sensitivity of option price to changes in underlying asset price ($\partial V / \partial S$) | Listed in both Use Case (p. 3) and Week 3 (p. 4) |
| **Gamma ($\Gamma$)** | Rate of change of Delta with respect to underlying price ($\partial^2 V / \partial S^2$) | Listed in Use Case (p. 3); omitted in Week 3 list (p. 4) |
| **Vega ($\nu$)** | Sensitivity of option price to volatility ($\partial V / \partial \sigma$) | Listed in Week 3 (p. 4); omitted in Use Case (p. 3) |
| **Theta ($\Theta$)** | Sensitivity of option price to passage of time ($\partial V / \partial t$) | Listed in Week 3 (p. 4); omitted in Use Case (p. 3) |

> **Pending Mentor / Team Confirmation:** `PROJECT.pdf` has inconsistent Greeks references between the Use Case summary (`Delta, Gamma`) and the Week 3 Financial Formulas row (`Delta, Vega, Theta`). **Final Greeks scope is marked as pending confirmation** (recommended: implement Delta, Gamma, Vega, and Theta together once confirmed).

---

## 7. End-to-End Execution Workflow

### Runtime Workflow (Target Integrated Application)

When the completed application runs from end to end, execution proceeds in the following sequence:

1. **Generate Mock Market Data:** The market data producer creates synthetic ticks (symbol/instrument ID, spot price, volatility, timestamp) for the 100,000-derivative portfolio.
2. **Publish Data to the Disruptor:** The producer claims preallocated slots in the LMAX Disruptor Ring Buffer, populates event fields, and publishes sequences without per-tick object allocation.
3. **Consume Events:** The Disruptor consumer processes batches of published tick events.
4. **Store Market Data in Off-Heap Memory:** The consumer writes the primitive `float` market parameters into contiguous `MemorySegment` buffers managed by an `Arena`.
5. **Execute Computation Path:** Depending on the selected CLI mode or benchmark run, the engine executes:
   - **Scalar baseline** on standard Java arrays,
   - **SIMD engine** loading from `MemorySegment` via `FloatVector.SPECIES_256`, or
   - **Native C integration** via `Linker`/`SymbolLookup` downcalls passing off-heap pointers.
6. **Calculate Option Prices and Greeks:** Computes Black-Scholes / Monte Carlo prices and the confirmed Greeks across the portfolio.
7. **Collect Performance Measurements:** Records execution latency, throughput (derivatives/sec), off-heap allocation stats, and JVM/ZGC behavior (e.g., via timing hooks or JDK Flight Recorder).
8. **Display Results Through the CLI:** Prints calculated sample/aggregate option prices, Greeks, accuracy deltas (SIMD/Native vs. Scalar), and a formatted latency/throughput report, then calls `Arena.close()` to deterministically release associated native allocations without waiting for GC (OS-reported memory usage may not decrease immediately).

### Runtime Flow vs. 4-Week Build Order

Do not confuse the **runtime execution order** above with the **4-week development order**:
- **Week 1** builds off-heap memory allocation and the scalar baseline *before* Disruptor ingestion exists (using synthetic static arrays/buffers).
- **Week 2** adds SIMD vectorization and native C bindings on top of Week 1's memory layout.
- **Week 3** connects live mock market-data ingestion (Disruptor) and computes the financial Greeks.
- **Week 4** tunes Generational ZGC, adds the CLI wrapper, and formats the full latency/throughput report.

---

## 8. Project Structure

### Current Repository Structure

```text
PanamaMatrix/
├── .gitignore                                 # Excludes build artifacts, IDE files, and local Docs/ files
├── README.md                                  # Root project documentation
├── assets/
│   └── architecture/
│       └── panamamatrix-architecture-reference.webp  # Copied visual reference image (not authoritative)
└── Docs/                                      # Local-only documents & diagrams (excluded from GitHub via .gitignore)
    ├── PROJECT.pdf                            # Original project specification (maintained locally)
    ├── Infotact_Solutions_Internship_Handbook.pdf  # Original internship handbook (maintained locally)
    └── ARCHITECTURE/
        └── Architecture.webp                  # Original local diagram (excluded from GitHub)
```

> **Note:** Application source code, JUnit tests, native C code, and the root `pom.xml` are currently **Planned** and have not been implemented yet.

### Proposed Target Project Structure (Not Yet Created)

Once the team approves the shared repository layout, a standard Maven + native C structure is proposed:

```text
PanamaMatrix/                                  # [PROPOSED]
├── pom.xml                                    # Root Maven build (JDK 25, Disruptor, JUnit, vector module flags)
├── native/                                    # [PROPOSED] Native C math library source & build scripts
│   └── src/
│       └── quant_math.c
├── src/
│   ├── main/
│   │   └── java/com/panamatrix/
│   │       ├── cli/                           # CLI entrypoint & latency/throughput report formatter
│   │       ├── memory/                        # Module 1: Arena & MemorySegment manager
│   │       ├── math/
│   │       │   ├── scalar/                    # Scalar Monte Carlo & Black-Scholes baseline
│   │       │   ├── simd/                      # Module 2: FloatVector.SPECIES_256 engine
│   │       │   └── natives/                   # Module 3: Linker & SymbolLookup FFM bindings
│   │       └── marketdata/                    # Module 4: Disruptor producer, event & consumer
│   └── test/
│       └── java/com/panamatrix/               # JUnit correctness, parity & Arena lifecycle tests
├── assets/
│   └── architecture/
│       └── panamamatrix-architecture-reference.webp  # Visual reference image (not authoritative)
└── Docs/                                      # Local-only original project PDFs and notes (not pushed to GitHub)
```

---

## 9. Prerequisites and Setup

### Required Software & Hardware

| Requirement | Project Target | Local Verification Status |
|---|---|---|
| **Java Development Kit (Compiler & Runtime)** | **JDK 25 LTS** (officially finalized and mandatory baseline for all four team members) | Observed `java 25.0.5.1 LTS` / `javac 25.0.5.1` on the current inspection machine; **every contributor must verify their own local Java installation** (`java -version` and `javac -version`) rather than assuming JDK 25 is already configured |
| **Apache Maven** | **Maven 3.9+** (recommended for JDK 25 support) | Must be verified locally by each contributor (`mvn -version`) |
| **Native C Compiler** | **GCC / Clang** (Linux/macOS) or **MSVC (`cl.exe`) / MinGW-w64 / Clang** (Windows) | Not found on PATH (`gcc` and `clang` unavailable in the earlier check); verify per machine |
| **System RAM** | **8 GB+ recommended** (at least >2 GB free physical RAM for the 2 GB off-heap allocation exercise) | Requires runtime check per developer machine |
| **CPU SIMD Support** | x86-64 with **AVX2** (or AVX-512) for native 256-bit `FloatVector.SPECIES_256` hardware lanes | Verify per machine; CPUs without 256-bit SIMD may fall back or emulate lanes |

### Required JDK 25 LTS Compiler & Runtime Configuration

**JDK 25 LTS** is the officially finalized and mandatory Java compiler and runtime baseline for all four team members. Do not assume JDK 25 is already configured—each contributor must verify both `java -version` and `javac -version` on their machine.

Because the **Vector API** (`jdk.incubator.vector`, JEP 508) remains an **incubating module in JDK 25** and FFM downcalls use restricted native access, compilation and execution require:

- **Vector API Incubator Module:** `--add-modules jdk.incubator.vector` (required at both compile time and runtime because `jdk.incubator.vector` remains an incubating module in JDK 25).
- **Native Access Permission:** `--enable-native-access=ALL-UNNAMED` (or the named application module if modularized) to allow `Linker` downcalls without restricted-method warnings or errors.
- **Generational ZGC (JDK 25):** `-XX:+UseZGC` (in JDK 25, ZGC is exclusively generational; `-XX:+ZGenerational` was removed in JDK 24 and is no longer used).

> **Setup Status:** **Planned.** Neither a root `pom.xml` nor a compiled CLI exists in the repository yet.

---

## 10. Build and Execution

> **Verification Notice:** None of the build, test, CLI, or benchmark commands below can be executed yet because the repository does not contain a root `pom.xml`, Java source files, or native C code. Mark these commands as **Planned / Unverified** until application code is implemented and tested.

### 1. Check Toolchain Versions (Run Locally)

Every contributor must run these checks locally to confirm JDK 25 LTS is active for both the Java runtime and compiler:

```powershell
java -version
javac -version
mvn -version
```

On Windows, verify your C compiler depending on toolchain:
```powershell
gcc --version        # MinGW-w64 / MSYS2
clang --version      # LLVM Clang
cl                   # Visual Studio Developer Command Prompt (MSVC)
```

### 2. Build Native C Shared Library (Planned)

- **Windows (MinGW-w64 / Clang):**
  ```powershell
  gcc -O3 -shared -o quant_math.dll native/src/quant_math.c
  ```
- **Linux:**
  ```bash
  gcc -O3 -fPIC -shared -o libquant_math.so native/src/quant_math.c -lm
  ```
- **macOS:**
  ```bash
  clang -O3 -shared -fPIC -o libquant_math.dylib native/src/quant_math.c
  ```

### 3. Build and Test with Maven (Planned — Pending Root `pom.xml`)

```powershell
mvn clean compile
mvn test
```

*(Note: Once created, the root `pom.xml` should configure `maven-compiler-plugin` and `maven-surefire-plugin` with `--add-modules jdk.incubator.vector` and `--enable-native-access=ALL-UNNAMED`.)*

### 4. Run the Application CLI with Generational ZGC (Planned)

```powershell
java --add-modules jdk.incubator.vector --enable-native-access=ALL-UNNAMED -XX:+UseZGC -jar target/panamatrix.jar
```

### 5. Run Benchmarks / Memory Inspection (Planned)

- **Inspect off-heap native memory (Native Memory Tracking):**
  ```powershell
  java -XX:NativeMemoryTracking=summary ...
  jcmd <PID> VM.native_memory summary
  ```
- **Record GC and CPU behavior with JDK Flight Recorder:**
  ```powershell
  java -XX:StartFlightRecording=duration=30s,filename=panamatrix.jfr -XX:+UseZGC ...
  ```
- **Run JMH benchmarks (Optional — if JMH is adopted by the team):**
  ```powershell
  mvn test-compile exec:java -Dexec.mainClass=org.openjdk.jmh.Main
  ```

---

## 11. Weekly Development Roadmap

Aligned with `PROJECT.pdf` (pp. 3–4) and `Infotact_Solutions_Internship_Handbook.pdf` (Monthly Cycle: 5th to 4th of next month):

| Phase | Dates (Handbook Cycle) | Track A: High-Performance Engineering | Track B: Financial Math & Integration | Current Status |
|---|---|---|---|---|
| **Week 1** | 5th – 11th | **Off-Heap Allocation:** Allocate a ~2 GB contiguous `MemorySegment` outside the JVM heap; write and verify `float` data safely. | **Algorithm Baseline:** Implement a standard scalar Java array Monte Carlo pricing simulation for baseline timing. | `Planned` |
| **Week 2** | 12th – 18th | **Vectorization:** Rewrite core mathematical loops using the Vector API (`FloatVector`) for parallel element-wise operations. | **C-Library Binding:** Use `Linker` and `SymbolLookup` to invoke a native C math library directly from Java using off-heap pointers. | `Planned` |
| **Mid-Project Review** | 20th – 27th | **SIMD Audit:** Benchmark Vector API vs. scalar baseline (target: 4x–8x mathematical speedup). | **Memory Leak Check:** Prove that `Arena.close()` deterministically releases associated off-heap native allocations without waiting for GC (note: OS-reported memory usage may not decrease immediately). | `Planned` |
| **Week 3** | 19th – 25th | **Data Ingestion:** Build the Disruptor market-data pipeline; write mock stock ticks into off-heap `MemorySegment` buffers. | **Financial Formulas:** Implement Greeks calculations (`Delta`, `Vega`, `Theta`; `Gamma` pending confirmation) using the vectorized math engine. | `Planned` |
| **Week 4** | 26th – 4th (next month) | **Generational ZGC:** Configure Generational ZGC for remaining on-heap objects and verify sub-millisecond pause targets. | **Refine & Polish:** Build a CLI to trigger runs and output a formatted latency/throughput report. | `Planned` |
| **Final Review** | 5th – 10th (next month) | Final review & viva of off-heap memory, SIMD execution, and ZGC profiling. | Final demonstration of integrated pricing engine and benchmark report. | `Planned` |

---

## 12. Performance Targets

The following metrics are **target goals** from `PROJECT.pdf` that must be measured and verified—not completed results:

| Metric | Project Target | Measurement / Verification Method | Current Status |
|---|---|---|---|
| **Portfolio Size** | **100,000 derivatives** | End-to-end portfolio pricing run | `Planned` |
| **Off-Heap Allocation Exercise** | **~2 GB contiguous native RAM** | `Arena` + `MemorySegment` byte size, OS Task Manager, and `jcmd <PID> VM.native_memory` | `Planned` |
| **SIMD Vector Width** | **256-bit (`FloatVector.SPECIES_256`, 8 `float` lanes)** | `FloatVector.SPECIES_256.length()` and JIT/benchmark checks on AVX2+ CPU | `Planned` |
| **SIMD Speedup** | **4x – 8x** over scalar Java array baseline | Paired timing / JMH benchmarks comparing scalar vs. Vector API kernels | `Planned` |
| **Ring Buffer Ingestion** | **Microsecond-level** tick ingestion latency | Timestamped Disruptor publish-to-off-heap-write latency percentiles | `Planned` |
| **GC Pause Times** | **Sub-millisecond** pauses under Generational ZGC | `-Xlog:gc*` and JDK Flight Recorder (`jfr`) pause-time events | `Planned` |

---

## 13. GitHub Collaboration Workflow

### Branching & Pull Request Model

Following the Infotact Internship Handbook, contributors work on their own feature/individual branch, and **`main` is reserved for reviewed, merged team progress**:

- `main` — Protected integration branch containing reviewed, merged code (Team Lead merges PRs).
- `<your-branch-name>` — Individual contributor branch for feature development and daily commits.

### Standard Contribution Flow

1. **Always work on your own branch** (never develop directly on `main` when working in a team; the handbook permits direct `main` commits only for a confirmed solo worker).
2. **Pull latest `main` changes regularly** to avoid merge conflicts.
3. **Make meaningful daily commits** to your own branch.
4. **Open a Pull Request (PR) against `main`** when a feature/task is ready.
5. **Team Lead reviews and merges** approved PRs into `main`.

### Basic Git Commands

```powershell
# 1. Check your current branch and working tree status
git branch
git status

# 2. Switch to your contributor branch
git checkout <your-branch-name>

# 3. Sync updates from main into your branch before starting work
git fetch origin
git merge origin/main

# 4. Stage, commit, and push your changes
git add <files>
git commit -m "Describe the meaningful change made"
git push -u origin <your-branch-name>
```

### Mandatory Internship Handbook Rules (Commit Days, Reviews & Grading)

Per `Infotact_Solutions_Internship_Handbook.pdf` (maintained locally and not included in this repository):

- **Mid Review Commit Requirement (Individual):** In the **14 days** before the Mid Review (held **20th–27th**), each active member must have valid commits on at least **10 different days** on their own branch.
- **Final Review Commit Requirement (Individual):** In the **20 days** before the Final Review (held **5th–10th** of the next month), each active member must have valid commits on **all 20 days (every single day, no gaps)** on their own branch.
- **What Counts as Valid Commits:** Meaningful code changes, documentation updates, `README.md` updates, configuration updates, assets, and merge commits. **Invalid:** empty commits, single-character edits, duplicated identical commits, or auto-generated spam commits.
- **Communication & Unresponsive Policy:** Respond to team messages within **24 hours**. A member unreachable for **48 hours** is reported to Infotact Solutions with proof and marked inactive; active members continue without waiting and maintain their daily commit requirements.
- **Evaluation Summary:** **70 marks total** (35 Mid + 35 Final: 20 implementation + 5 viva + 5 attendance + 5 social media video each); minimum **45/70** required for stipend eligibility (expected benchmark **53/70**), **plus** mandatory GitHub commit days.

---

## 14. Team Responsibilities

> **Proposal Notice:** The module ownership split below is a **proposed starting assignment** for a 4-member team. Actual teammate names are marked `TBD` until confirmed by the team and documented in the official Work Distribution Document (due before Month 1 Mid Review).

| Role Placeholder | Assigned Member | Primary Module Ownership | Key Deliverables |
|---|---|---|---|
| **Member A** | `TBD` | **Module 1 & 3:** Foreign Memory Manager & Native C Integration | `Arena`/`MemorySegment` allocator, 2 GB leak-free lifecycle test, C math library, `Linker`/`SymbolLookup` downcalls |
| **Member B** | `TBD` | **Financial Algorithms:** Monte Carlo, Black-Scholes & Greeks | Scalar Monte Carlo baseline, analytical Black-Scholes, Greeks (`Delta`, `Gamma`, `Vega`, `Theta`), numerical correctness tests |
| **Member C** | `TBD` | **Module 2:** SIMD Math Engine (`Vector API`) | `FloatVector.SPECIES_256` kernels, scalar-vs-SIMD accuracy & speedup benchmarks, JFR/JMH profiling |
| **Member D** | `TBD` | **Module 4 & App Integration:** Disruptor, ZGC & CLI | Mock tick producer, Disruptor Ring Buffer -> `MemorySegment` writer, Generational ZGC flags, CLI & report generator |

**Shared Responsibilities:** Cross-module integration, unit/integration tests, Pull Request reviews, `README.md` maintenance, and viva preparation require collaboration across all four members. The **Team Lead** also manages branch/merge hygiene, Work Distribution tracking, dashboard integration, and review scheduling.

---

## 15. Testing, Benchmarking and Validation

To verify correctness and performance targets, the project should implement automated checks and repeatable validation runs across ten areas:

1. **Off-Heap Memory Allocation & Lifecycle:** Verify ~2 GB `MemorySegment` allocation, 64-byte alignment, read/write bounds integrity, and deterministic release of native allocations upon `Arena.close()` without waiting for GC (using `Arena` scope / segment checks and `jcmd <PID> VM.native_memory`, while recognizing that OS-reported memory usage in Task Manager / `ps` may not decrease immediately).
2. **Black-Scholes Correctness:** Unit test call/put prices in JUnit against known analytical textbook/reference values and edge cases ($T \to 0$, deep in/out-of-the-money).
3. **Monte Carlo Results:** Validate convergence behavior against Black-Scholes European prices as path counts increase (using deterministic seeds in unit tests).
4. **Financial Greeks:** Validate `Delta`, `Vega`, `Theta` (and `Gamma` if confirmed) using analytical formulas and finite-difference bump-and-reprice cross-checks.
5. **Scalar vs. SIMD Numerical Accuracy:** Compare scalar outputs against `FloatVector.SPECIES_256` outputs across all 100,000 instruments (including non-multiple-of-8 tail lengths) within defined floating-point epsilon tolerance.
6. **SIMD Speedup:** Measure scalar vs. Vector API kernel throughput after JIT warmup (via JMH if adopted, or dedicated warmup/timed harness) against the 4x–8x target.
7. **Native Function Calls:** Test `Linker` + `SymbolLookup` downcall bindings, argument/pointer passing, and result parity against Java scalar math.
8. **Market-Data Ingestion:** Verify mock tick generation produces valid ranges and updates portfolio state cleanly.
9. **Disruptor Ring Buffer Behavior:** Verify single/multi-producer publishing, preallocated event reuse (no runaway heap churn), backpressure behavior, and accurate writes into `MemorySegment` buffers.
10. **Generational ZGC & Runtime Performance:** Run under `-XX:+UseZGC -Xlog:gc*` and record with **JDK Flight Recorder (JFR)** to verify GC pause durations (sub-millisecond target) and absence of unexpected allocation stalls.

---

## 16. Known Risks and Pending Decisions

| # | Area | Risk / Unresolved Question | Status |
|---|---|---|---|
| 1 | **JDK 25 LTS Local Verification** | **JDK 25 LTS is finalized and mandatory for all four team members**, but contributors may have older JDKs on `PATH` unless checked locally. | **Finalized (JDK 25 mandatory) — verify each contributor's `java -version` and `javac -version`** |
| 2 | **Vector API Incubator Flags** | Because the Vector API remains an incubating module in JDK 25, `jdk.incubator.vector` requires explicit `--add-modules jdk.incubator.vector` in Maven compiler, test runner, IDE, and `java` runtime commands (alongside `--enable-native-access=ALL-UNNAMED` and `-XX:+UseZGC`). | **Flags finalized — pending root `pom.xml` setup** |
| 3 | **Native C Toolchain on Windows** | Windows contributors need a compatible C compiler (MSVC, MinGW-w64, or Clang) and matching ABI (x64) to compile `.dll` libraries for FFM. | **Pending team setup guide** |
| 4 | **CPU SIMD Hardware Support** | Older or virtualized CPUs without AVX2/AVX-512 may not achieve 4x–8x speedup with `FloatVector.SPECIES_256`. | **Hardware risk — needs per-machine check** |
| 5 | **Physical RAM for 2 GB Exercise** | Committing 2 GB off-heap alongside JVM heap and IDE processes can cause swapping or OOM on 8 GB machines. | **Environment risk — document min free RAM** |
| 6 | **Confined vs. Shared `Arena`** | `Arena.ofConfined()` throws `WrongThreadException` if accessed across threads; multi-threaded Disruptor + pricing workers require `Arena.ofShared()` or thread-confined handoff. | **Pending architecture decision** |
| 7 | **Exact Greeks Scope** | `PROJECT.pdf` mentions `Delta, Gamma` on p. 3 and `Delta, Vega, Theta` on p. 4. | **Pending mentor confirmation** |
| 8 | **Native Library Choice** | Decide between writing a small custom C math library vs. bundling/installing OpenBLAS or another external BLAS library across Windows/Linux/macOS. | **Pending team/mentor decision** |
| 9 | **Disruptor Event Design** | Finalize event struct fields, Ring Buffer size (power of 2), wait strategy (`YieldingWaitStrategy` vs. `BusySpinWaitStrategy` vs. `SleepingWaitStrategy`), and batch-write layout into `MemorySegment`. | **Pending Week 3 design** |
| 10 | **Local `Docs/` Exclusion** | Original PDFs (`/Docs/PROJECT.pdf`, `/Docs/Infotact_Solutions_Internship_Handbook.pdf`) and `/Docs/ARCHITECTURE/` are excluded via `.gitignore` and kept local rather than pushed to GitHub. | **Configured in `.gitignore`** |

---

## 17. Documentation and References

### Project Documents & Visual References

> **Note:** The original project documents (`PROJECT.pdf` and `Infotact_Solutions_Internship_Handbook.pdf`, along with the original `Docs/ARCHITECTURE/Architecture.webp`) are maintained locally and are **not** included in the GitHub repository.

- **Original Project Specification (`PROJECT.pdf`, local-only):** Official Infotact Solutions project specification (*Advanced Java Engineering, Vol. IV*) — maintained locally, excluded from GitHub.
- **Original Internship Handbook (`Infotact_Solutions_Internship_Handbook.pdf`, local-only):** Official internship SOP (v1.1), review calendar, commit rules, and evaluation rubric — maintained locally, excluded from GitHub.
- [panamamatrix-architecture-reference.webp](assets/architecture/panamamatrix-architecture-reference.webp) — Copied original architecture visual reference (not authoritative; refer to [Section 4](#4-system-architecture) for the corrected Mermaid architecture and technical comparison notes).

### Verified External Official References

- **Java 25 Foreign Function & Memory API (`java.lang.foreign`):** [Oracle JDK 25 API Specification](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/package-summary.html) and [Java 25 FFM Developer Guide](https://docs.oracle.com/en/java/javase/25/core-libs/foreign-function-and-memory-api.html)
- **JDK 25 Vector API (Tenth Incubator):** [OpenJDK JEP 508](https://openjdk.org/jeps/508) *(verified via search summary)*
- **LMAX Disruptor:** [LMAX-Exchange/disruptor GitHub Repository](https://github.com/LMAX-Exchange/disruptor) and [Official User Guide](https://lmax-exchange.github.io/disruptor/)

---

## 18. Contribution and Project Status

### How We Maintain This README

- Update module statuses, build commands, and project structure **only when code is actually merged** into `main` (or documented clearly per branch).
- Record confirmed mentor/team decisions in Sections 6, 14, and 16 as they are resolved.
- Keep all performance metrics strictly backed by reproducible benchmark output and environment details (CPU, RAM, JDK build, JVM flags).

### Current Implementation Status

Status convention: `Planned` → `In Progress` → `Implemented` → `Tested`

| Component / Deliverable | Status | Notes |
|---|---|---|
| Root `README.md` (Documentation) | `Implemented` | Project documentation, JDK 25 LTS baseline, architecture, workflow, and verification plan |
| `.gitignore` (Exclusion Rules) | `Implemented` | Excludes build artifacts, IDE files, `/Docs/PROJECT.pdf`, `/Docs/Infotact_Solutions_Internship_Handbook.pdf`, and `/Docs/ARCHITECTURE/` |
| `assets/architecture/panamamatrix-architecture-reference.webp` | `Implemented` | Copied visual reference image (not authoritative; Mermaid diagram in Section 4 is authoritative) |
| Root Maven configuration (`pom.xml`) | `Planned` | Not yet created in the repository |
| Module 1: Foreign Memory Manager (2 GB Off-Heap) | `Planned` | Application implementation not yet started |
| Scalar Monte Carlo & Black-Scholes Baseline | `Planned` | Application implementation not yet started |
| Module 2: SIMD Math Engine (`FloatVector.SPECIES_256`) | `Planned` | Application implementation not yet started |
| Module 3: Native C Library & FFM Bindings | `Planned` | Application implementation not yet started |
| Module 4: Disruptor Market-Data Pipeline | `Planned` | Application implementation not yet started |
| Financial Greeks (`Delta`, `Gamma`, `Vega`, `Theta`) | `Planned` | Final Greeks scope pending confirmation |
| Generational ZGC Tuning & JFR Profiling | `Planned` | Not yet configured or profiled |
| CLI & Latency/Throughput Report | `Planned` | Application implementation not yet started |
