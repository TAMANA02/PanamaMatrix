
package marketdata;

import com.lmax.disruptor.RingBuffer;
import com.lmax.disruptor.YieldingWaitStrategy;
import com.lmax.disruptor.dsl.Disruptor;
import com.lmax.disruptor.dsl.ProducerType;
import com.lmax.disruptor.util.DaemonThreadFactory;

public final class TickIngestionPipeline implements AutoCloseable {

    private final Disruptor<TickEvent> disruptor;
    private final RingBuffer<TickEvent> ringBuffer;
    private final StorageWriter writer;
    private long published;
    private boolean closed;

    /** ringSize must be a power of 2. */
    public TickIngestionPipeline(TickSink sink, int ringSize) {
        this.writer = new StorageWriter(sink);
        this.disruptor = new Disruptor<>(
                TickEvent::new,
                ringSize,
                DaemonThreadFactory.INSTANCE,
                ProducerType.SINGLE,
                new YieldingWaitStrategy());
        this.disruptor.handleEventsWith(writer);
        this.ringBuffer = disruptor.start();
    }

    public void publish(long timestamp, float bid, float ask, long bidQty, long askQty) {
        long seq = ringBuffer.next();
        try {
            TickEvent e = ringBuffer.get(seq);
            e.timestamp = timestamp;
            e.bid = bid;
            e.ask = ask;
            e.bidQty = bidQty;
            e.askQty = askQty;
        } finally {
            ringBuffer.publish(seq);
        }
        published++;
    }

    public long publishedCount() { return published; }
    public long writtenCount() { return writer.writtenCount(); }
    public long rejectedCount() { return writer.rejectedCount(); }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            disruptor.shutdown();
        }
    }
}
