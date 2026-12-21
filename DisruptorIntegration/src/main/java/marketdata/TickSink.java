package marketdata;

@FunctionalInterface
public interface TickSink {
    void insert(long timestamp, float bid, float ask, long bidQty, long askQty);
}