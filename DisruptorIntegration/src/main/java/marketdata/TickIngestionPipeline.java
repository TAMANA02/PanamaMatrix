package marketdata;

import com.lmax.disruptor.RingBuffer;
import com.lmax.disruptor.WaitStrategy;
import com.lmax.disruptor.YieldingWaitStrategy;
import com.lmax.disruptor.dsl.Disruptor;
import com.lmax.disruptor.dsl.ProducerType;
import com.lmax.disruptor.util.DaemonThreadFactory;
import org.HdrHistogram.SingleWriterRecorder;

public final class TickIngestionPipeline implements AutoCloseable {

    private final Disruptor<TickEvent> disruptor;
    private final RingBuffer<TickEvent> ringBuffer;
    private final StorageWriter writer;
    private long published;                 // touched only by the producer thread
    private boolean closed;

    /** ringSize must be a power of 2. */
    public TickIngestionPipeline(TickSink sink, int ringSize) {
        this(sink, ringSize, null);
    }

    /** latency may be null (no measurement). */
    public TickIngestionPipeline(TickSink sink, int ringSize, SingleWriterRecorder latency) {
        this(sink, ringSize, latency, new YieldingWaitStrategy());
    }

    public TickIngestionPipeline(TickSink sink, int ringSize,
                                 SingleWriterRecorder latency, WaitStrategy waitStrategy) {
        this.writer = new StorageWriter(sink, latency);
        this.disruptor = new Disruptor<>(
                TickEvent::new,
                ringSize,
                DaemonThreadFactory.INSTANCE,
                ProducerType.SINGLE,
                waitStrategy);
        this.disruptor.handleEventsWith(writer);
        this.ringBuffer = disruptor.start();
    }

    public void publish(long timestamp, float bid, float ask, long bidQty, long askQty) {
        long seq = ringBuffer.next();       // waits if the ring is full (backpressure)
        try {
            TickEvent e = ringBuffer.get(seq);
            e.timestamp = timestamp;
            e.bid = bid;
            e.ask = ask;
            e.bidQty = bidQty;
            e.askQty = askQty;
            e.publishNanos = System.nanoTime();   // stamped last, so it excludes the claim wait
        } finally {
            ringBuffer.publish(seq);
        }
        published++;
    }

    /** Blocks until the consumer has processed (written or rejected) this many ticks. */
    public void awaitProcessed(long count) {
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (writer.writtenCount() + writer.rejectedCount() < count) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("Consumer did not finish within 30 seconds.");
            }
            Thread.onSpinWait();
        }
    }

    public long publishedCount() { return published; }
    public long writtenCount() { return writer.writtenCount(); }
    public long rejectedCount() { return writer.rejectedCount(); }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            disruptor.shutdown();   // waits until every published tick is consumed
        }
    }
}