
# Project Panama — Implementation Details

> Living implementation record. Update this file when code or validated behavior changes. Proposed work is kept separate from implemented work.

## 1. Current implementation

### Off-heap allocation and storage

- `OffHeapMemoryAllocation` owns allocation and lifetime of the native memory.
- `OffHeapFloatStorage` manages market observations in one `MemorySegment`, using a Structure of Arrays (SoA) layout.
- Each observation occupies **32 bytes**:

  | Region | Type | Bytes per observation |
    |---|---:|---:|
  | Timestamp | `long` | 8 |
  | Bid price | `float` | 4 |
  | Ask price | `float` | 4 |
  | Bid quantity | `long` | 8 |
  | Ask quantity | `long` | 8 |
  | **Total** | | **32** |

- Storage supports individual reads, absolute-sequence reads, timestamp lookup, and contiguous batch reads.
- Circular reuse is used after physical capacity is reached.
- `MarketDataBatch` exposes read-only views of the five regions. It is a view of the original memory, not a snapshot; the backing slots must not be reused while a consumer is still reading them.
- The allocation uses a shared arena for cross-thread access. A shared arena does not itself provide synchronization or prevent overwrites.

### Sequence coordination — current SPSC model

`OffHeapFloatStorage` has a Single-Producer Single-Consumer (SPSC) coordination mechanism:

- A published-sequence counter indicates which observations have been made available.
- A consumed-sequence counter tracks the next observation not yet acknowledged by the consumer.
- The producer publishes only after writing all fields of an observation.
- `VarHandle` release/acquire operations provide the publication visibility ordering; compare-and-set is used for safe consumer progress updates.
- The producer checks the unconsumed distance against capacity and rejects an insertion that would overwrite unconsumed data.
- `advanceConsumedSequence()` validates forward-only progress and prevents acknowledgement beyond the published boundary.
- `readBySequence()` and `readContiguousBatch()` are bounded by the available/protected sequence range.

This is an SPSC mechanism, not a general multi-consumer registry.

### Vector API processing

- `VectorDataService` connects `OffHeapFloatStorage` to `VectorProcessor`.
- `processBatch(firstSequence, batchSize)` retrieves a batch and processes it.
- `process(batch)` processes a batch that has already been retrieved.
- `VectorProcessor` uses the incubating Vector API (`FloatVector` / `VectorSpecies`) to calculate:
    - Mid-price: `(bid + ask) / 2`
    - Spread: `ask - bid`
- Remaining elements that do not fill a complete vector are handled by scalar processing.
- `ProcessedData` exposes the first sequence, element count, and off-heap result segments for mid-prices and spreads.
- Vector output uses a separate output arena. That arena must remain open while downstream code accesses the result segments.

### Validation and session

- `FloatStorageSession` provides interactive validation/inspection commands, including `status`, `read`, `seq`, `timestamp`, `next`, `batch`, `generate`, `vector`, and `quit`.
- `status` reports storage and sequence information.
- `next` reads and acknowledges the next SPSC observation.
- `vector` acknowledges the number of observations actually processed, rather than blindly acknowledging the requested batch size.
- Multithreaded memory allocation and access methods have been tested successfully.
- The SPSC publication/consumption path and overwrite protection have been implemented. Do not describe this as multi-consumer validation.

## 2. Current component responsibilities

| Component | Responsibility | Current state |
|---|---|---|
| `OffHeapMemoryAllocation` | Allocate, expose, and own the native-memory lifetime | Implemented |
| `OffHeapFloatStorage` | SoA storage, sequence access, batch access, SPSC coordination | Implemented |
| `StoredMarketData` | Represent one retrieved observation | Implemented |
| `MarketDataBatch` | Read-only views over a contiguous raw-data range | Implemented |
| `DummyMarketDataGenerator` | Generate observations for testing | Implemented |
| `VectorProcessor` | SIMD mid-price and spread calculations | Implemented |
| `VectorDataService` | Retrieve raw batches and invoke vector processing | Implemented |
| `ProcessedData` | Expose calculated result segments and sequence metadata | Implemented |
| `FloatStorageSession` | Interactive validation and inspection | Implemented |
| Disruptor/feed adapter | Receive and dispatch incoming market data | External/team-owned; integration not yet established here |
| Native C/C++ consumer | Consume memory through an FFM/native boundary | Interface requirements documented; end-to-end integration not confirmed |

## 3. Data access and lifetime contract

- Reuse the existing `OffHeapFloatStorage` instance; consumers should not allocate duplicate copies of the raw dataset.
- Use `read()` for a retained logical index, `readBySequence()` for an absolute sequence, and `findByTimestamp()` for timestamp lookup.
- Use `readContiguousBatch()` for high-volume raw-data access. A returned batch may contain fewer observations than requested, especially near the circular-buffer boundary.
- A batch cannot be treated as an immutable snapshot. Its read-only views prevent writes through those views, but do not prevent the producer from reusing the underlying slots.
- The engine/lifecycle owner closes the original allocation only after all consumers have stopped using it.
- The owner of the Vector output arena keeps it open until all downstream users have finished with the corresponding `ProcessedData`.
- Native code cannot consume Java object references as native pointers. Native integration needs a defined FFM boundary, valid addresses/layouts/lengths, and explicit lifetime guarantees.

## 4. Completed and validated work

1. Native-memory allocation and SoA storage for 32-byte observations.
2. Individual, sequence-based, timestamp-based, and contiguous-batch access.
3. Read-only `MarketDataBatch` views for downstream Java processing.
4. Circular storage reuse and sequence metadata.
5. SPSC publication and acknowledgement using `VarHandle` ordering.
6. SPSC overwrite protection when observations remain unconsumed.
7. Vector API mid-price and spread processing, including scalar tail handling.
8. `ProcessedData` output contract and session integration.
9. Multithreaded memory allocation and access-method testing.

## 5. Current limitations and work not yet implemented

### Multiple independent consumers

- The current sequence gate is SPSC: it tracks one consumer's progress.
- It does not yet register multiple consumers with independent sequence positions.
- It does not yet calculate the safe reuse point from the slowest active consumer.
- Deregistration and handling of a consumer that stops or fails are not yet established.

### Parallel Vector API workers

- Independent worker cursors alone do not allocate distinct, non-overlapping work.
- There is no confirmed range dispatcher that assigns sequence ranges to workers.
- There is no completed in-flight/completed-range tracker for out-of-order worker completion.
- There is no coordinator that acknowledges a range only after its processing has completed successfully.
- Parallel workers performing multiple calculations per range are a planned extension, not part of the current validated SPSC implementation.

### Continuous producer integration

- The storage exposes an insertion path that an external producer can call for each observation.
- The engine is a storage layer; it is not itself a market-feed adapter.
- The external Disruptor-like pipeline is owned by another team member. End-to-end feed-to-storage integration is not confirmed complete.
- The current SPSC full-capacity behavior rejects an insertion rather than providing a complete multi-consumer backpressure policy.
- A read-only batch view alone does not protect data from overwrite; retention coordination must be extended before concurrent multi-consumer processing.

### Native integration and output lifecycle

- The native access contract is documented, but a complete native C/C++ consumer path is not confirmed.
- Vector results currently use output-arena allocations. A bounded reuse/reclamation strategy for long-running processing is still needed.

## 6. Next implementation steps

1. **Generalize consumer tracking:** introduce consumer registration, unique consumer IDs, independent acknowledged sequences, and deregistration.
2. **Protect retention for all consumers:** allow slot reuse only when every active consumer has advanced beyond the data occupying that slot. Define behavior for stalled or failed consumers.
3. **Add range assignment for Vector API workers:** assign non-overlapping sequence ranges as workers become available; track assigned, in-flight, and completed ranges.
4. **Coordinate completion and acknowledgement:** acknowledge only successfully completed ranges, while handling out-of-order completion without advancing past unfinished work.
5. **Integrate the external producer:** connect the Disruptor/event handler to the storage insertion API and define what happens when storage has no reusable capacity.
6. **Stress-test the concurrent pipeline:** test slow consumers, capacity saturation, wraparound, worker failure, interruption, shutdown, and concurrent reads/writes.
7. **Benchmark before optimizing:** compare the current single-worker SIMD path with parallel SIMD workers and measure throughput, latency, and memory overhead.
8. **Complete native integration and output-memory lifecycle:** validate the native boundary and introduce bounded output-buffer reuse or explicit result reclamation.

## 7. Important implementation boundary

The off-heap module owns native-memory allocation/lifetime, raw-data layout, storage access, sequence coordination, and the contract that makes data available to consumers. The external feed/Disruptor, Monte Carlo calculations, and other domain-specific calculations remain separate modules. Integrate through the storage and batch/result contracts rather than duplicating those responsibilities here.

