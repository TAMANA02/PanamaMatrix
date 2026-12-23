package com.panamatrix.math.simd;

import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Reusable output buffers for one batch. Gamma and vega are identical for calls
 * and puts. Reporting views are read-only and valid until the arena closes.
 */
public final class PricingResults {
    public enum Field {
        CALL_PRICE, PUT_PRICE, CALL_DELTA, PUT_DELTA, GAMMA, VEGA, CALL_THETA, PUT_THETA
    }

    private final MemorySegment[] columns = new MemorySegment[Field.values().length];
    private final int size;
    private final long firstSequence;

    public PricingResults(Arena arena, OptionBatch input) {
        size = input.size();
        firstSequence = input.firstSequence();
        for (Field field : Field.values()) {
            columns[field.ordinal()] = arena.allocate((long) size * Float.BYTES, 64);
        }
    }

    public int size() { return size; }
    public long firstSequence() { return firstSequence; }

    public float at(Field field, int index) {
        return columns[field.ordinal()].getAtIndex(JAVA_FLOAT, index);
    }

    public MemorySegment view(Field field) {
        return columns[field.ordinal()].asReadOnly();
    }

    MemorySegment writable(Field field) {
        return columns[field.ordinal()];
    }
}
