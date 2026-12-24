
package processing.vector;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

public record ProcessedData(
        long firstSequence,
        long elementCount,
        MemorySegment midPrices,
        MemorySegment spreads
) {
    public ProcessedData {
        if (firstSequence < 0 || elementCount <= 0) {
            throw new IllegalArgumentException(
                    "Invalid processed data metadata."
            );
        }

        if (midPrices == null || spreads == null) {
            throw new IllegalArgumentException(
                    "Output memory cannot be null."
            );
        }

        long expectedBytes = Math.multiplyExact(
                elementCount, Float.BYTES
        );

        if (midPrices.byteSize() != expectedBytes
                || spreads.byteSize() != expectedBytes) {
            throw new IllegalArgumentException(
                    "Invalid output memory size."
            );
        }

        if (!midPrices.isReadOnly() || !spreads.isReadOnly()) {
            throw new IllegalArgumentException(
                    "Output views must be read-only."
            );
        }
    }

    public float midPriceAt(long index) {
        checkIndex(index);
        return midPrices.getAtIndex(ValueLayout.JAVA_FLOAT, index);
    }

    public float spreadAt(long index) {
        checkIndex(index);
        return spreads.getAtIndex(ValueLayout.JAVA_FLOAT, index);
    }

    private void checkIndex(long index) {
        if (index < 0 || index >= elementCount) {
            throw new IndexOutOfBoundsException(
                    "Invalid index: " + index
            );
        }
    }
}
