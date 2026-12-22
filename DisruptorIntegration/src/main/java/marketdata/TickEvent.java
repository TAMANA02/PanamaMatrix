package marketdata;

public final class TickEvent {
    public long timestamp;
    public float bid;
    public float ask;
    public long bidQty;
    public long askQty;
    public long publishNanos;
}