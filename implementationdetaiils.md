
## Off-Heap Market Data Storage – Implementation Update (16 December 2026)

### 1. Implementation Completed

Implemented the initial `OffHeapFloatStorage` design for storing incoming market tick data directly in off-heap memory using Java Project Panama (`MemorySegment`).

**Storage architecture:**

- Structure of Arrays (SoA) approach instead of storing complete tick objects.
- A single allocated `MemorySegment` manages the off-heap storage.
- Separate memory regions are maintained for:
    - Timestamp – `long`
    - Bid Price – `float`
    - Ask Price – `float`
    - Bid Quantity – `long`
    - Ask Quantity – `long`
- Memory consumption: **32 bytes per market observation**.
- Circular buffer mechanism implemented to reuse allocated memory.
- Older market observations are overwritten when the storage reaches its capacity instead of continuously allocating new memory.
- `StoredMarketData` represents the market data returned when reading stored observations.

### 2. Memory Access Architecture – Planned API

The off-heap storage will provide controlled access methods so other project modules can retrieve market information without directly managing memory allocation or memory offsets.

The following methods are planned for `OffHeapFloatStorage`:

| Method | Purpose |
|---|---|
| `insert(...)` | Insert incoming market tick data into off-heap memory. |
| `read(int index)` | Retrieve a complete market observation. |
| `findByTimestamp(long timestamp)` | Locate market data using its timestamp. |
| `getSize()` | Return the number of currently stored observations. |
| `getCapacity()` | Return the maximum storage capacity. |
| `getWriteSequence()` | Track the total number of inserted observations. |
| `getBid(int index)` | Retrieve bid price directly. |
| `getAsk(int index)` | Retrieve ask price directly. |
| `getTimestamp(int index)` | Retrieve observation timestamp. |
| `getBidQuantity(int index)` | Retrieve bid quantity. |
| `getAskQuantity(int index)` | Retrieve ask quantity. |
| `getBidView()` / `getAskView()` | Provide controlled access to the respective off-heap memory regions for bulk calculations. |

*These accessors are the planned public API; they should not be considered implemented until added and validated.*

### 3. Integration With Monte Carlo Simulation

The storage module will act as the market-data provider for the Monte Carlo simulation module.

**Expected data flow:**

1. Market data is inserted into `OffHeapFloatStorage`.
2. The simulation module requests the required observations through the storage access API.
3. Bid prices, ask prices, quantities and timestamps are retrieved from off-heap memory.
4. The simulation module uses the retrieved market information as input for pricing and risk calculations.
5. Simulation results are returned independently of the storage implementation.

**Planned integration modules:**

- `MonteCarloSimulation` – Core simulation logic.
- `OptionParameters` – Option-related input parameters.
- `MonteCarloResult` – Stores simulation results.
- `MonteCarloRunner` – Coordinates simulation execution and market-data retrieval.

### 4. Upcoming Development

- Complete `OffHeapFloatStorage` validation.
- Implement and test all memory access methods.
- Integrate the storage module with the Monte Carlo simulation.
- Establish a scalar Java-array implementation as a performance baseline.
- Explore Java Vector API for optimized calculations.
- Explore native C integration for performance comparison.

### 5. Module Responsibility

**Off-Heap Storage Module:** Responsible for allocation, memory management, market tick insertion, circular memory reuse and controlled data access.

**Monte Carlo Module:** Responsible for retrieving market observations and performing simulations, pricing calculations and risk analysis.

The storage module will expose the required access methods so simulation developers can work with market data without needing to understand the underlying allocation, memory offsets or circular-buffer implementation.
