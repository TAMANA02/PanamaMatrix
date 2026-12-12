public interface TickStorage extends AutoCloseable {
    void allocateMemory();
    void insertTick(
            long timestamp,
            double bid,
            double ask,
            long bidQty,
            long askQty
    );
    void readTick(long timestamp);
    long getTickCount();
    void displayAllTicks();
    @Override
    void close();
}