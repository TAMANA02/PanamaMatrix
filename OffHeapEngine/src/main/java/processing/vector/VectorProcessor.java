package processing.vector;

import storage.numeric.MarketDataBatch;

import java.lang.foreign.MemorySegment;
import java.nio.ByteOrder;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorSpecies;

public class VectorProcessor {

    private static final VectorSpecies<Float> SPECIES =
            FloatVector.SPECIES_PREFERRED;

    public ProcessedData process(
            MarketDataBatch batch,
            MemorySegment midPriceOutput,
            MemorySegment spreadOutput
    ) {

        if (batch == null) {
            throw new IllegalArgumentException("Batch cannot be null.");
        }

        if (midPriceOutput == null || spreadOutput == null) {
            throw new IllegalArgumentException("Output memory cannot be null.");
        }

        int length = Math.toIntExact(batch.elementCount());

        long requiredBytes = Math.multiplyExact((long) length, Float.BYTES);

        if (midPriceOutput.byteSize() < requiredBytes
                || spreadOutput.byteSize() < requiredBytes) {
            throw new IllegalArgumentException("Insufficient output memory.");
        }

        if (midPriceOutput.isReadOnly() || spreadOutput.isReadOnly()) {
            throw new IllegalArgumentException("Output memory must be writable.");
        }

        int upperBound = SPECIES.loopBound(length);

        int i = 0;

        // SIMD processing
        for (; i < upperBound; i += SPECIES.length()) {

            long byteOffset = (long) i * Float.BYTES;

            FloatVector bidVector = FloatVector.fromMemorySegment(
                    SPECIES,
                    batch.bidPrices(),
                    byteOffset,
                    ByteOrder.nativeOrder()
            );

            FloatVector askVector = FloatVector.fromMemorySegment(
                    SPECIES,
                    batch.askPrices(),
                    byteOffset,
                    ByteOrder.nativeOrder()
            );

            FloatVector midVector =
                    bidVector.add(askVector).mul(0.5f);

            FloatVector spreadVector =
                    askVector.sub(bidVector);

            midVector.intoMemorySegment(
                    midPriceOutput,
                    byteOffset,
                    ByteOrder.nativeOrder()
            );

            spreadVector.intoMemorySegment(
                    spreadOutput,
                    byteOffset,
                    ByteOrder.nativeOrder()
            );
        }

        // Scalar processing for remaining elements
        for (; i < length; i++) {

            float bid = batch.bidAt(i);
            float ask = batch.askAt(i);

            float midPrice = (bid + ask) / 2.0f;
            float spread = ask - bid;

            midPriceOutput.setAtIndex(
                    java.lang.foreign.ValueLayout.JAVA_FLOAT,
                    i,
                    midPrice
            );

            spreadOutput.setAtIndex(
                    java.lang.foreign.ValueLayout.JAVA_FLOAT,
                    i,
                    spread
            );
        }

        return new ProcessedData(
                batch.firstSequence(),
                batch.elementCount(),
                midPriceOutput.asSlice(0, requiredBytes).asReadOnly(),
                spreadOutput.asSlice(0, requiredBytes).asReadOnly()
        );
    }
}