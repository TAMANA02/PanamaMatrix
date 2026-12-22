package processing.vector;
import java.lang.foreign.MemorySegment;

public record  ProcessedData(
        long firstSequence,
        long elementCount,
        MemorySegment midPrices,
        MemorySegment spreads
){
    public ProcessedData {

        if (firstSequence < 0 || elementCount <= 0) {
            throw new IllegalArgumentException(
                    "Invalid processed data metadata."
            );
        }

        if (midPrices == null || spreads == null) {
            throw new IllegalArgumentException(
                    "Output memory segments cannot be null."
            );
        }

        long requiredBytes = Math.multiplyExact(
                elementCount,
                Float.BYTES
        );

        if (midPrices.byteSize() != requiredBytes
                || spreads.byteSize() != requiredBytes) {

            throw new IllegalArgumentException(
                    "Invalid output memory region sizes."
            );
        }
    }
}
