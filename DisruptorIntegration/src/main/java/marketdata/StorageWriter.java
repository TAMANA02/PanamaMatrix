package marketdata;

import com.lmax.disruptor.EventHandler;

import java.util.concurrent.atomic.AtomicLong;

public final class StorageWriter implements EventHandler<TickEvent> {

    private final TickSink sink;
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();

    public StorageWriter(TickSink sink) {
        this.sink = sink;
    }

    @Override
    public void onEvent(TickEvent e, long sequence, boolean endOfBatch) {
        try {
            sink.insert(e.timestamp, e.bid, e.ask, e.bidQty, e.askQty);
            written.incrementAndGet();
        } catch (RuntimeException ex) {
            rejected.incrementAndGet();   // skip the bad tick and keep consuming
        }
    }

    public long writtenCount() {
        return written.get();
    }

    public long rejectedCount() {
        return rejected.get();
    }
}