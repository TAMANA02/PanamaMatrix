package com.panamatrix.math.simd;

import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import java.lang.foreign.MemorySegment;
import java.util.Objects;
import processing.vector.ProcessedData;

/**
 * Five columns in the same sequence order. Memory belongs to the caller.
 * Keep all segments alive and their contents unchanged until pricing finishes.
 * Rates and volatility are annual decimals. Maturity is in years.
 */
public record OptionBatch(long firstSequence, int size, MemorySegment spot,
        MemorySegment strike, MemorySegment volatility, MemorySegment rate,
        MemorySegment years) {

    public OptionBatch {
        if (size < 0 || firstSequence < 0) {
            throw new IllegalArgumentException("Negative size or starting sequence");
        }
        spot = column(spot, size, "spot");
        strike = column(strike, size, "strike");
        volatility = column(volatility, size, "volatility");
        rate = column(rate, size, "rate");
        years = column(years, size, "years");

        // Validate once, outside the benchmark. Negative interest rates are allowed.
        for (int i = 0; i < size; i++) {
            float s = spot.getAtIndex(JAVA_FLOAT, i);
            float k = strike.getAtIndex(JAVA_FLOAT, i);
            float v = volatility.getAtIndex(JAVA_FLOAT, i);
            float r = rate.getAtIndex(JAVA_FLOAT, i);
            float t = years.getAtIndex(JAVA_FLOAT, i);
            if (!Float.isFinite(s) || !Float.isFinite(k) || !Float.isFinite(v)
                    || !Float.isFinite(r) || !Float.isFinite(t)
                    || s <= 0 || k <= 0 || v < 0 || t < 0) {
                throw new IllegalArgumentException("Invalid option inputs at row " + i);
            }
        }
    }

    /** Use only when the bid and ask describe the underlying asset. */
    public static OptionBatch fromMidPrices(ProcessedData data, MemorySegment strike,
            MemorySegment volatility, MemorySegment rate, MemorySegment years) {
        return new OptionBatch(data.firstSequence(), Math.toIntExact(data.elementCount()),
                data.midPrices(), strike, volatility, rate, years);
    }

    private static MemorySegment column(MemorySegment segment, int size, String name) {
        Objects.requireNonNull(segment, name);
        if (segment.byteSize() != (long) size * Float.BYTES) {
            throw new IllegalArgumentException(name + " must contain exactly " + size + " floats");
        }
        return segment.asReadOnly();
    }
}
