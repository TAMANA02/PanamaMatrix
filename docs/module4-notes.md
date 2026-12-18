# LMAX Disruptor (Low-Latency Tick Ingestion)

Module 4 = market-data ingestion through a Disruptor ring buffer into off-heap storage.

## 1. What the Disruptor is

- A lock-free, high-throughput, low-latency way to pass events from one thread to another.
- It replaces a normal blocking queue (such as `ArrayBlockingQueue`), which uses locks and allocates objects.
- Core idea: one **preallocated circular array** (the ring buffer), plus **sequence numbers** that tell each side how far it may go.

Why it fits PanamaMatrix: ticks arrive fast, we want no per-tick allocation (less GC pressure), and We want low-latency hand-off from the producer thread to the consumer thread, and we will measure the actual latency through benchmarks.

## 2. Ring buffer

- A fixed-size array of **event objects created once at startup** (through an `EventFactory`, for example `TickEvent::new`).
- Size must be a **power of 2** (for example 1024, 16384, 131072). This lets the slot be found with a bit mask instead of a modulo: `index = sequence & (size - 1)`.
- Events are **reused**, never replaced. A producer overwrites the fields of an existing event instead of creating a new one.
- Because slots are reused, an event must be fully overwritten on every publish (no stale fields left from an earlier tick).

## 3. Sequences

- A sequence is a `long` counter that only goes up (0, 1, 2, ...). The slot for sequence `n` is `n & (size - 1)`.
- The ring buffer has a **cursor**: the highest sequence the producer has published.
- Each consumer has its own **sequence**: the last event it has finished.
- Sequences are padded to avoid false sharing (two threads writing neighbouring variables on one cache line).
- A producer may not move more than one full ring ahead of the slowest consumer. This is how **backpressure** works.

## 4. Producer side

Steps to publish one event:

1. `long seq = ringBuffer.next();` claims a slot. It **blocks** (waits) if the ring is full.
2. `TickEvent e = ringBuffer.get(seq);` gets the preallocated event.
3. Fill in the fields.
4. `ringBuffer.publish(seq);` makes it visible to consumers.

Rules:

- Always call `publish(seq)` in a `finally` block after `next()`. A claimed-but-unpublished slot would stall consumers.
- Alternative: `ringBuffer.publishEvent(translator, ...)` (an `EventTranslator`) does the claim/fill/publish steps safely, with no lambda-capture allocation if you use the typed translators.
- `ProducerType.SINGLE`: one producer thread; faster. `ProducerType.MULTI`: several producer threads; slower because they must coordinate.

## 5. Consumer side (event handlers)

- A consumer implements `EventHandler<TickEvent>`:
  `void onEvent(TickEvent event, long sequence, boolean endOfBatch)`
- The framework runs a `BatchEventProcessor` loop on its own thread. It waits (wait strategy) for new sequences, then calls `onEvent` for each available sequence in order.
- **Batching:** if 50 events are published while the handler was busy, it processes all 50 in one pass; `endOfBatch` is true on the last one. Use it to do work once per batch (for example flush, signal the pricing step, record latency).
- Handlers must not keep a reference to the event after `onEvent` returns. The slot will be reused. Copy the fields out (this is what we do when writing to off-heap memory).
- Events within one handler are processed **in order**.
- Handlers must not keep a reference to the event after onEvent returns.

## 6. Handler dependencies

- `disruptor.handleEventsWith(a)` registers a handler.
- `disruptor.handleEventsWith(a).then(b)` means `b` sees an event only after `a` has finished it. Possible use: `a` writes to storage, `b` triggers pricing.
- `handleEventsWith(a, b)` runs `a` and `b` in parallel on separate threads (each sees every event).

## 7. Wait strategies

| Strategy | Latency | CPU use | Notes |
|---|---|---|---|
| `BusySpinWaitStrategy` | Lowest | 100% of a core | Needs a spare core |
| `YieldingWaitStrategy` | Very low | High | Good default for benchmarks |
| `SleepingWaitStrategy` | Higher | Low | Spins, yields, then sleeps briefly |
| `BlockingWaitStrategy` | Highest | Lowest | Uses a lock and condition; default |

To do: benchmark all four with the same workload and record results.

## 8. Backpressure

- If consumers are slower than the producer, the producer eventually reaches the point where the next slot has not yet been consumed. `next()` then waits.
- `tryNext()` is the non-blocking variant: it throws `InsufficientCapacityException` instead of waiting. Use it only if dropping or rejecting a tick is acceptable.
- Decision to make: block, drop, or report. Default for now: block.

## 9. Memory visibility

- Everything the producer writes to the event before `publish(seq)` is guaranteed visible to the consumer when it sees that sequence. Publishing acts as the memory barrier.
- Never modify an event after publishing it.
- Never read an event outside `onEvent` for its sequence.

## 10. Exceptions and shutdown

- Exceptions thrown by an event handler are passed to the configured ExceptionHandler. The default handler is used if none is configured. The exception handler determines whether processing continues or terminates. Set one with `disruptor.setDefaultExceptionHandler(...)` (log, count, and decide whether to continue).
- `disruptor.shutdown()` waits until all published events have been consumed, then stops. `disruptor.halt()` stops immediately.
- Order at shutdown: stop the producer, `disruptor.shutdown()`, and only then close the storage and its arena.

## 11. How Module 4 fits PanamaMatrix

```text
MockTickProducer / replay
        |  next(), fill, publish()
        v
Ring buffer of preallocated TickEvent (on-heap)
        |  onEvent(..., endOfBatch)
        v
StorageWriter handler (copies fields)
        v
TickStorage.insertTick(...)  ->  off-heap MemorySegment (Module 1)
        v
Pricing / SIMD / native C read the stored data (Modules 2 and 3)
```

- The ring buffer and its event objects live on the Java heap and are managed by the JVM garbage collector.
- The actual garbage collector depends on the JVM configuration. 
- The ticks in the ring are not zero-copy; the handler **copies** the field values into off-heap memory.
- The ring size and the storage capacity are two **independent** settings.
- Event design: primitive fields only (`long`, `double` or `float`), no `String` or boxed types.

## 12. Integration points to confirm with the team

- Storage thread safety: the consumer runs on its own thread, so the arena type must allow it (shared arena or storage created on that thread).
- What happens when storage is full.
- When the pricing step may read the data.
- Final field types for ticks.

## 13. Terms

| Term | Meaning |
|---|---|
| Ring buffer | Fixed circular array of preallocated events |
| Event | Mutable, reusable object in a slot |
| Sequence | Increasing `long` position counter |
| Cursor | Producer's highest published sequence |
| Claim | Reserving the next slot with `next()` |
| Publish | Making a filled slot visible to consumers |
| Gating sequence | The slowest consumer sequence that limits the producer |
| Batch | Group of ready events processed in one loop |
| Wait strategy | How a consumer waits for new events |
| Backpressure | Producer waiting because consumers lag |
| False sharing | Two threads slowing each other by writing the same cache line |

## 14. Study checklist

- [ ] Read the official Disruptor user guide and the GitHub README
- [ ] Run the smallest example (one producer, one printing handler)
- [ ] Explain the ring buffer, sequences and `endOfBatch` in my own words
- [ ] Try each wait strategy and note the difference
- [ ] Force backpressure with a slow handler and watch the producer wait
- [ ] Write a handler that throws, and add an exception handler
- [ ] Shut down cleanly with `shutdown()`

## 15. Open design decisions (mine)

- Ring size: start at 1024, then test larger sizes.
- Wait strategy: start with `YieldingWaitStrategy`, then compare.
- Full ring: block for now.
- Single producer, single writer handler for now.
- Latency measurement: nanoTime stamp in the event, histogram in the handler.

## 16. Resources

- LMAX Disruptor user guide - https://lmax-exchange.github.io/disruptor/user-guide/index.html
- Disruptor DSL Github source - https://github.com/LMAX-Exchange/disruptor
- Event Handler API Documentation - https://lmax-exchange.github.io/disruptor/javadoc/com.lmax.disruptor/com/lmax/disruptor/ExceptionHandlers.html
- HdrHistogram documentation (for latency percentiles) - https://github.com/HdrHistogram/HdrHistogram