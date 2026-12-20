
# Storage findings (19 Dec)
- Storage class: storage.numeric.OffHeapFloatStorage, method insert(long, float, float, long, long)
- Circular buffer: totalWritten keeps counting, oldest data is overwritten
- Arena in memory/OffHeapMemoryAllocation is Arena.ofConfined(); my tests use my own Arena.ofShared()
- MarketDataBatch: five read-only views, never crosses the wrap point
- Dummy generator: validation/DummyMarketDataGenerator.create(sequence)
