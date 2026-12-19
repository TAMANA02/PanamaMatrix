package storage.numeric;




public record StoredMarketData(
        long sequence,
        long timestamp,
        float bid,
        float ask,
        long bidQty,
        long askQty
) {
}
