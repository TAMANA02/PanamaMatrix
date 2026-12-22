package marketdata;

import com.lmax.disruptor.EventHandler;
import org.HdrHistogram.SingleWriterRecorder;

import java.util.concurrent.atomic.AtomicLong;

public final class StorageWriter implements EventHandler<TickEvent> {

    private static final long MAX_TRACKABLE_NANOS = 60_000_000_000L;

    private final TickSink sink;
    private final SingleWriterRecorder latency;
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();

    public StorageWriter(TickSink sink) {
        this(sink, null);
    }

    public StorageWriter(TickSink sink, SingleWriterRecorder latency) {
        this.sink = sink;
        this.latency = latency;
    }

    @Override
    public void onEvent(TickEvent e, long sequence, boolean endOfBatch) {
        try {
            sink.insert(e.timestamp, e.bid, e.ask, e.bidQty, e.askQty);

            if (latency != null) {
                long nanos = System.nanoTime() - e.publishNanos;
                latency.recordValue(
                        Math.max(0L, Math.min(nanos, MAX_TRACKABLE_NANOS))
                );
            }

            written.incrementAndGet();

        } catch (RuntimeException ex) {
            rejected.incrementAndGet();
        }
    }

    public long writtenCount() {
        return written.get();
    }

    public long rejectedCount() {
        return rejected.get();
    }
}