package processing.vector;

import storage.numeric.MarketDataBatch;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorSpecies;

public class VectorProcessor {

    private static final VectorSpecies<Float> SPECIES =
            FloatVector.SPECIES_PREFERRED;

    private static final ByteOrder BYTE_ORDER =
            ByteOrder.nativeOrder();

    public ProcessedData process(
            MarketDataBatch batch,
            MemorySegment midPriceOutput,
            MemorySegment spreadOutput) {

        if (batch == null) {
            throw new IllegalArgumentException(
                    "MarketDataBatch cannot be null."
            );
        }

        if (midPriceOutput == null || spreadOutput == null) {
            throw new IllegalArgumentException(
                    "Output memory cannot be null."
            );
        }

        long count = batch.elementCount();

        long requiredBytes = Math.multiplyExact(
                count,
                Float.BYTES
        );

        validateOutput(midPriceOutput, requiredBytes);
        validateOutput(spreadOutput, requiredBytes);

        MemorySegment bids = batch.bidPrices();
        MemorySegment asks = batch.askPrices();

        int vectorLength = SPECIES.length();

        long i = 0;

        // Process complete vectors.
        for (; i <= count - vectorLength; i += vectorLength) {

            long byteOffset = i * Float.BYTES;

            FloatVector bidVector =
                    FloatVector.fromMemorySegment(
                            SPECIES,
                            bids,
                            byteOffset,
                            BYTE_ORDER
                    );

            FloatVector askVector =
                    FloatVector.fromMemorySegment(
                            SPECIES,
                            asks,
                            byteOffset,
                            BYTE_ORDER
                    );

            // Mid-price = (Bid + Ask) / 2
            FloatVector midVector =
                    bidVector.add(askVector).mul(0.5f);

            // Spread = Ask - Bid
            FloatVector spreadVector =
                    askVector.sub(bidVector);

            // Store results directly into output memory.
            midVector.intoMemorySegment(
                    midPriceOutput,
                    byteOffset,
                    BYTE_ORDER
            );

            spreadVector.intoMemorySegment(
                    spreadOutput,
                    byteOffset,
                    BYTE_ORDER
            );
        }

        // Process remaining elements using scalar operations.
        for (; i < count; i++) {

            float bid = bids.getAtIndex(
                    ValueLayout.JAVA_FLOAT,
                    i
            );

            float ask = asks.getAtIndex(
                    ValueLayout.JAVA_FLOAT,
                    i
            );

            float midPrice = (bid + ask) / 2.0f;
            float spread = ask - bid;

            midPriceOutput.setAtIndex(
                    ValueLayout.JAVA_FLOAT,
                    i,
                    midPrice
            );

            spreadOutput.setAtIndex(
                    ValueLayout.JAVA_FLOAT,
                    i,
                    spread
            );
        }

        return new ProcessedData(
                batch.firstSequence(),
                count,
                midPriceOutput.asReadOnly(),
                spreadOutput.asReadOnly()
        );
    }

    private void validateOutput(
            MemorySegment output,
            long requiredBytes) {

        if (!output.scope().isAlive()) {
            throw new IllegalStateException(
                    "Output memory has been released."
            );
        }

        if (output.isReadOnly()) {
            throw new IllegalArgumentException(
                    "Output memory must be writable."
            );
        }

        if (output.byteSize() != requiredBytes) {
            throw new IllegalArgumentException(
                    "Output memory size does not match batch size."
            );
        }
    }

    public int getVectorLength() {
        return SPECIES.length();
    }
}