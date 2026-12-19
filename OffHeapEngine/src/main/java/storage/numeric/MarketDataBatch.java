
package storage.numeric;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

public record MarketDataBatch(
        long firstSequence,
        long elementCount,
        MemorySegment timestamps,
        MemorySegment bidPrices,
        MemorySegment askPrices,
        MemorySegment bidQuantities,
        MemorySegment askQuantities
) {

    public MarketDataBatch {

        if (firstSequence < 0 || elementCount <= 0) {
            throw new IllegalArgumentException(
                    "Invalid batch metadata."
            );
        }

        if (timestamps == null || bidPrices == null
                || askPrices == null
                || bidQuantities == null
                || askQuantities == null) {

            throw new IllegalArgumentException(
                    "Memory views cannot be null."
            );
        }

        long longBytes =
                Math.multiplyExact(elementCount, Long.BYTES);

        long floatBytes =
                Math.multiplyExact(elementCount, Float.BYTES);

        if (timestamps.byteSize() != longBytes
                || bidQuantities.byteSize() != longBytes
                || askQuantities.byteSize() != longBytes
                || bidPrices.byteSize() != floatBytes
                || askPrices.byteSize() != floatBytes) {

            throw new IllegalArgumentException(
                    "Invalid memory region sizes."
            );
        }

        if (!timestamps.isReadOnly()
                || !bidPrices.isReadOnly()
                || !askPrices.isReadOnly()
                || !bidQuantities.isReadOnly()
                || !askQuantities.isReadOnly()) {

            throw new IllegalArgumentException(
                    "All batch views must be read-only."
            );
        }
    }

    public long timestampAt(long index) {
        checkIndex(index);
        return timestamps.getAtIndex(
                ValueLayout.JAVA_LONG, index);
    }

    public float bidAt(long index) {
        checkIndex(index);
        return bidPrices.getAtIndex(
                ValueLayout.JAVA_FLOAT, index);
    }

    public float askAt(long index) {
        checkIndex(index);
        return askPrices.getAtIndex(
                ValueLayout.JAVA_FLOAT, index);
    }

    public long bidQtyAt(long index) {
        checkIndex(index);
        return bidQuantities.getAtIndex(
                ValueLayout.JAVA_LONG, index);
    }

    public long askQtyAt(long index) {
        checkIndex(index);
        return askQuantities.getAtIndex(
                ValueLayout.JAVA_LONG, index);
    }

    private void checkIndex(long index) {

        if (index < 0 || index >= elementCount) {
            throw new IndexOutOfBoundsException(
                    "Invalid batch index: " + index
            );
        }
    }
}
