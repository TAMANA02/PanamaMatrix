package marketdata;

import org.junit.jupiter.api.Test;
import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SafeReadTest {

    private static final int TICKS = 200_000;
    private static final int STORAGE_SLOTS = 1 << 18;    // 262,144 > TICKS, so the storage never wraps

    @Test
    void readerSeesCorrectDataForEverySlotCoveredByWrittenCount() throws Exception {
        try (Arena arena = Arena.ofShared()) {
            OffHeapFloatStorage storage =
                    new OffHeapFloatStorage(arena.allocate(32L * STORAGE_SLOTS, 64));
            MemorySegment bids = storage.getBidPricesView();
            MemorySegment asks = storage.getAskPricesView();

            AtomicReference<Throwable> failure = new AtomicReference<>();
            AtomicLong verified = new AtomicLong();

            try (TickIngestionPipeline pipeline =
                         new TickIngestionPipeline(storage::insert, 1024)) {

                Thread reader = new Thread(() -> {
                    try {
                        long checked = 0;
                        long deadline = System.nanoTime() + 30_000_000_000L;
                        while (checked < TICKS) {
                            long n = pipeline.writtenCount();        // atomic read
                            if (n == checked) {
                                if (System.nanoTime() > deadline) {
                                    throw new IllegalStateException("reader timed out at " + checked);
                                }
                                Thread.onSpinWait();
                                continue;
                            }
                            for (; checked < n; checked++) {
                                StoredMarketData expected = ReferenceTickFactory.create(checked);
                                float bid = bids.getAtIndex(ValueLayout.JAVA_FLOAT, checked);
                                float ask = asks.getAtIndex(ValueLayout.JAVA_FLOAT, checked);
                                assertEquals(expected.bid(), bid, "bid at slot " + checked);
                                assertEquals(expected.ask(), ask, "ask at slot " + checked);
                            }
                        }
                        verified.set(checked);
                    } catch (Throwable t) {
                        failure.set(t);
                    }
                }, "safe-reader");
                reader.start();

                for (int i = 0; i < TICKS; i++) {
                    StoredMarketData d = ReferenceTickFactory.create(i);
                    pipeline.publish(d.timestamp(), d.bid(), d.ask(), d.bidQty(), d.askQty());
                }

                reader.join(30_000);
                assertFalse(reader.isAlive(), "reader did not finish");
                assertEquals(0, pipeline.rejectedCount());
            }

            if (failure.get() != null) {
                fail("reader saw wrong data while the pipeline was running", failure.get());
            }
            assertEquals(TICKS, verified.get());
        }
    }
}