package com.panamatrix.math.simd;

import static com.panamatrix.math.simd.PricingResults.Field.*;
import static jdk.incubator.vector.VectorOperators.*;
import java.lang.foreign.MemorySegment;
import java.nio.ByteOrder;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;

/** European calls and puts on a non-dividend-paying underlying. */
public final class SimdBlackScholes {
    public static final VectorSpecies<Float> SPECIES = FloatVector.SPECIES_256;
    private static final ByteOrder ORDER = ByteOrder.nativeOrder();
    private static final FloatVector ONE = FloatVector.broadcast(SPECIES, 1.0f);
    private static final float INV_SQRT_2PI = 0.3989422804f;

    private SimdBlackScholes() {}

    public static void price(OptionBatch input, PricingResults output) {
        if (input.size() != output.size() || input.firstSequence() != output.firstSequence()) {
            throw new IllegalArgumentException("Output must match the input sequence and size");
        }
        int end = SPECIES.loopBound(input.size());
        for (int i = 0; i < end; i += SPECIES.length()) {
            priceBlock(input, output, (long) i * Float.BYTES, null);
        }
        if (end < input.size()) {
            VectorMask<Float> tail = SPECIES.indexInRange(end, input.size());
            priceBlock(input, output, (long) end * Float.BYTES, tail);
        }
    }

    private static FloatVector load(MemorySegment column, long offset, VectorMask<Float> mask) {
        if (mask == null) {
            return FloatVector.fromMemorySegment(SPECIES, column, offset, ORDER);
        }
        // Fill unused lanes with 1 to keep division and logarithms well-defined.
        return FloatVector.fromMemorySegment(SPECIES, column, offset, ORDER, mask)
                .blend(1.0f, mask.not());
    }

    private static void store(FloatVector value, MemorySegment column,
            long offset, VectorMask<Float> mask) {
        if (mask == null) {
            value.intoMemorySegment(column, offset, ORDER);
        } else {
            value.intoMemorySegment(column, offset, ORDER, mask);
        }
    }

    private static FloatVector density(FloatVector x) {
        return x.mul(x).mul(-0.5f).lanewise(EXP).mul(INV_SQRT_2PI);
    }

    // Abramowitz and Stegun 26.2.17. Approximate N(-|x|) using Horner's method.
    private static FloatVector normalTail(FloatVector x, FloatVector pdf) {
        FloatVector z = ONE.div(x.abs().mul(0.2316419f).add(1.0f));
        FloatVector polynomial = z.mul(1.330274429f).sub(1.821255978f)
                .mul(z).add(1.781477937f)
                .mul(z).sub(0.356563782f)
                .mul(z).add(0.319381530f);
        return polynomial.mul(z).mul(pdf);
    }

    private static void priceBlock(OptionBatch in, PricingResults out,
            long offset, VectorMask<Float> mask) {
        FloatVector s = load(in.spot(), offset, mask);
        FloatVector k = load(in.strike(), offset, mask);
        FloatVector vol = load(in.volatility(), offset, mask);
        FloatVector r = load(in.rate(), offset, mask);
        FloatVector t = load(in.years(), offset, mask);

        FloatVector discountedK = k.mul(r.mul(t).neg().lanewise(EXP));
        FloatVector rootT = t.sqrt();
        FloatVector width = vol.mul(rootT);
        VectorMask<Float> deterministic = width.eq(0.0f);
        FloatVector safeWidth = width.blend(1.0f, deterministic);
        FloatVector d1 = s.div(k).lanewise(LOG)
                .add(vol.mul(vol).mul(0.5f).add(r).mul(t)).div(safeWidth);
        FloatVector d2 = d1.sub(width);

        FloatVector pdf = density(d1);
        FloatVector tail1 = normalTail(d1, pdf);
        FloatVector tail2 = normalTail(d2, density(d2));
        VectorMask<Float> pos1 = d1.compare(GE, 0.0f);
        VectorMask<Float> pos2 = d2.compare(GE, 0.0f);
        FloatVector n1 = tail1.blend(ONE.sub(tail1), pos1);
        FloatVector n2 = tail2.blend(ONE.sub(tail2), pos2);
        FloatVector minusN1 = ONE.sub(tail1).blend(tail1, pos1);
        FloatVector minusN2 = ONE.sub(tail2).blend(tail2, pos2);

        FloatVector call = s.mul(n1).sub(discountedK.mul(n2)).max(0.0f);
        FloatVector put = discountedK.mul(minusN2).sub(s.mul(minusN1)).max(0.0f);
        FloatVector callDelta = n1;
        FloatVector putDelta = minusN1.neg();
        FloatVector gamma = pdf.div(s.mul(safeWidth));
        FloatVector vega = s.mul(pdf).mul(rootT);
        FloatVector timeDecay = s.mul(pdf).mul(vol).mul(-0.5f)
                .div(rootT.blend(1.0f, deterministic));
        FloatVector interest = r.mul(discountedK);
        FloatVector callTheta = timeDecay.sub(interest.mul(n2));
        FloatVector putTheta = timeDecay.add(interest.mul(minusN2));

        // Only replace the affected lanes. A batch may mix expired and live rows.
        if (deterministic.anyTrue()) {
            FloatVector diff = s.sub(discountedK);
            FloatVector step = ONE.blend(0.0f, diff.lt(0.0f)).blend(0.5f, diff.eq(0.0f));
            call = call.blend(diff.max(0.0f), deterministic);
            put = put.blend(diff.neg().max(0.0f), deterministic);
            callDelta = callDelta.blend(step, deterministic);
            putDelta = putDelta.blend(step.sub(1.0f), deterministic);
            gamma = gamma.blend(0.0f, deterministic);
            FloatVector limitVega = s.mul(INV_SQRT_2PI).mul(rootT)
                    .blend(0.0f, diff.compare(NE, 0.0f));
            vega = vega.blend(limitVega, deterministic);
            // Set expiry to positive zero after negating the carry term.
            callTheta = callTheta.blend(interest.mul(step).neg(), deterministic)
                    .blend(0.0f, t.eq(0.0f));
            putTheta = putTheta.blend(interest.mul(ONE.sub(step)), deterministic)
                    .blend(0.0f, t.eq(0.0f));
        }

        store(call, out.writable(CALL_PRICE), offset, mask);
        store(put, out.writable(PUT_PRICE), offset, mask);
        store(callDelta, out.writable(CALL_DELTA), offset, mask);
        store(putDelta, out.writable(PUT_DELTA), offset, mask);
        store(gamma, out.writable(GAMMA), offset, mask);
        store(vega, out.writable(VEGA), offset, mask);
        store(callTheta, out.writable(CALL_THETA), offset, mask);
        store(putTheta, out.writable(PUT_THETA), offset, mask);
    }
}
