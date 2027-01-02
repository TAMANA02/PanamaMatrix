package com.panamatrix.math.simd;

import static com.panamatrix.math.simd.PricingResults.Field.*;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static org.junit.jupiter.api.Assertions.*;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import processing.vector.VectorProcessor;
import storage.numeric.OffHeapFloatStorage;

class SimdBlackScholesTest {
    private static MemorySegment floats(float... data) {
        return MemorySegment.ofArray(data);
    }

    private static MemorySegment repeat(int n, float value) {
        float[] values = new float[n];
        Arrays.fill(values, value);
        return floats(values);
    }

    private static OptionBatch batch(float[] spots, float[] vols, float[] rates, float[] years) {
        return new OptionBatch(0, spots.length, floats(spots), repeat(spots.length, 100),
                floats(vols), floats(rates), floats(years));
    }

    private static PricingResults check(Arena arena, OptionBatch input) {
        var scalar = new ScalarBlackScholes(input);
        scalar.price();
        var output = new PricingResults(arena, input);
        SimdBlackScholes.price(input, output);
        Module2Demo.verify(scalar, output);
        return output;
    }

    @Test
    void textbookCallPutAndGreeks() {
        try (var arena = Arena.ofConfined()) {
            var input = batch(new float[]{100}, new float[]{0.20f}, new float[]{0.05f}, new float[]{1});
            var out = check(arena, input);
            assertEquals(10.45058357, out.at(CALL_PRICE, 0), 0.00004);
            assertEquals(5.57352602, out.at(PUT_PRICE, 0), 0.00004);
            assertEquals(0.63683065, out.at(CALL_DELTA, 0), 0.000002);
            assertEquals(-0.36316935, out.at(PUT_DELTA, 0), 0.000002);
            assertEquals(0.01876202, out.at(GAMMA, 0), 0.000001);
            assertEquals(37.52403469, out.at(VEGA, 0), 0.00005);
            assertEquals(-6.41402755, out.at(CALL_THETA, 0), 0.00005);
            assertEquals(-1.65788042, out.at(PUT_THETA, 0), 0.00005);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 15, 16, 17, 100000, 100003})
    void everyOutputAgreesForModule1Data(int count) {
        assertEquals(8, SimdBlackScholes.SPECIES.length());
        try (var arena = Arena.ofConfined()) {
            var input = Module2Demo.sampleBatch(arena, count);
            var output = check(arena, input);
            assertEquals(count, output.size());
            for (int i = 0; i < count; i++) {
                double s = input.spot().getAtIndex(JAVA_FLOAT, i);
                double k = input.strike().getAtIndex(JAVA_FLOAT, i);
                double t = input.years().getAtIndex(JAVA_FLOAT, i);
                double r = input.rate().getAtIndex(JAVA_FLOAT, i);
                assertEquals(s - k * Math.exp(-r * t),
                        output.at(CALL_PRICE, i) - output.at(PUT_PRICE, i), 0.0001);
                assertTrue(output.at(CALL_PRICE, i) >= 0 && output.at(PUT_PRICE, i) >= 0);
            }
        }
    }

    @Test
    void handlesZeroSizeWithoutReading() {
        try (var arena = Arena.ofConfined()) {
            var input = batch(new float[0], new float[0], new float[0], new float[0]);
            assertEquals(0, check(arena, input).size());
        }
    }

    @Test
    void mixesExpiryAndZeroVolatilityWithRegularAndExtremeOptions() {
        try (var arena = Arena.ofConfined()) {
            var in = batch(new float[]{90, 100, 110, 100, 120, 100, 5, 500, 105},
                    new float[]{.2f, .2f, .2f, 0, 0, .2f, .1f, .1f, 0},
                    new float[]{.05f, .05f, .05f, 0, .03f, -.02f, 0, 0, 0},
                    new float[]{0, 0, 0, 1, 1, .0001f, 1, 1, 0});
            var out = check(arena, in);
            assertEquals(10f, out.at(PUT_PRICE, 0));
            assertEquals(0.5f, out.at(CALL_DELTA, 1));
            assertEquals(10f, out.at(CALL_PRICE, 2));
            assertEquals(0f, out.at(CALL_THETA, 2));
            assertEquals(39.894228, out.at(VEGA, 3), 0.00002);
            assertEquals(120 - 100 * Math.exp(-.03), out.at(CALL_PRICE, 4), 0.00002);
            assertEquals(95f, out.at(PUT_PRICE, 6));
            assertEquals(400f, out.at(CALL_PRICE, 7));
            assertEquals(5f, out.at(CALL_PRICE, 8));
        }
    }

    @Test
    void handlesWrappedStorageInTwoBatchesAndPreservesSequence() {
        try (var arena = Arena.ofConfined()) {
            var storage = new OffHeapFloatStorage(arena.allocate(32L * 10, 64));
            for (int i = 0; i < 13; i++) {
                storage.insert(i, 99 + i, 101 + i, 10, 20);
            }
            long first = storage.getOldestSequence();
            assertEquals(3, first);
            int batches = 0;
            while (first < storage.getTotalWritten()) {
                var ticks = storage.readContiguousBatch(first, 10).orElseThrow();
                int n = Math.toIntExact(ticks.elementCount());
                var data = new VectorProcessor().process(ticks,
                        arena.allocate(n * 4L, 64), arena.allocate(n * 4L, 64));
                assertEquals(100.0f + first, data.midPriceAt(0));
                var in = OptionBatch.fromMidPrices(data, repeat(n, 100), repeat(n, .2f),
                        repeat(n, .05f), repeat(n, 1));
                var output = check(arena, in);
                assertEquals(first, output.firstSequence());
                first += output.size();
                batches++;
            }
            assertEquals(2, batches);
            assertEquals(13, first);
        }
    }

    @Test
    void rejectsIncorrectLengthsAndInvalidInputs() {
        var one = floats(1f);
        assertThrows(IllegalArgumentException.class,
                () -> new OptionBatch(0, 2, one, one, one, one, one));
        assertThrows(IllegalArgumentException.class,
                () -> new OptionBatch(0, 1, floats(0), one, one, one, one));
        assertThrows(IllegalArgumentException.class,
                () -> new OptionBatch(0, 1, one, one, floats(-.1f), one, one));
        assertThrows(IllegalArgumentException.class,
                () -> new OptionBatch(0, 1, one, one, one, floats(Float.NaN), one));
        assertThrows(IllegalArgumentException.class,
                () -> new OptionBatch(0, 1, one, one, one, one, floats(-1)));
    }

    @Test
    void reportingViewIsReadOnlyAndExpiresWithArena() {
        MemorySegment view;
        try (var arena = Arena.ofConfined()) {
            var input = Module2Demo.sampleBatch(arena, 3);
            var out = check(arena, input);
            view = out.view(CALL_PRICE);
            assertTrue(view.isReadOnly());
            assertEquals(12, view.byteSize());
            assertThrows(IllegalArgumentException.class,
                    () -> SimdBlackScholes.price(Module2Demo.sampleBatch(arena, 4), out));
        }
        assertThrows(IllegalStateException.class, () -> view.getAtIndex(JAVA_FLOAT, 0));
    }

    @Test
    void greeksAgreeWithIndependentBumpAndReprice() {
        // Use an independent integral for the normal CDF, so both kernels cannot
        // pass this check by sharing the same polynomial approximation error.
        try (var arena = Arena.ofConfined()) {
            var input = batch(new float[]{106}, new float[]{.25f}, new float[]{.03f}, new float[]{.75f});
            var out = check(arena, input);
            double s = 106, v = .25, t = .75;
            double h = .01, bump = .0001;
            for (boolean call : new boolean[]{true, false}) {
                double base = referencePrice(call, s, v, t);
                double up = referencePrice(call, s + h, v, t);
                double down = referencePrice(call, s - h, v, t);
                double delta = (up - down) / (2 * h);
                double gamma = (up - 2 * base + down) / (h * h);
                double vega = (referencePrice(call, s, v + bump, t)
                        - referencePrice(call, s, v - bump, t)) / (2 * bump);
                double theta = (referencePrice(call, s, v, t - bump)
                        - referencePrice(call, s, v, t + bump)) / (2 * bump);
                assertEquals(base, out.at(call ? CALL_PRICE : PUT_PRICE, 0), 0.00005);
                assertEquals(delta, out.at(call ? CALL_DELTA : PUT_DELTA, 0), 0.000002);
                assertEquals(gamma, out.at(GAMMA, 0), 0.000001);
                assertEquals(vega, out.at(VEGA, 0), 0.00005);
                assertEquals(theta, out.at(call ? CALL_THETA : PUT_THETA, 0), 0.00005);
            }
        }
    }

    private static double referencePrice(boolean call, double spot, double sigma, double t) {
        double sign = call ? 1 : -1;
        double d1 = (Math.log(spot / 100) + (0.03 + sigma * sigma / 2) * t) / (sigma * Math.sqrt(t));
        double d2 = d1 - sigma * Math.sqrt(t);
        return sign * (spot * integralCdf(sign * d1)
                - 100 * Math.exp(-0.03 * t) * integralCdf(sign * d2));
    }

    private static double integralCdf(double x) {
        // Simpson integration from 0 to x, for the moderate d1 and d2 in this test.
        int n = 256;
        double h = x / n;
        double sum = 1 + Math.exp(-0.5 * x * x);
        for (int i = 1; i < n; i++) {
            double point = i * h;
            sum += (i % 2 == 0 ? 2 : 4) * Math.exp(-0.5 * point * point);
        }
        return 0.5 + sum * h / (3 * Math.sqrt(2 * Math.PI));
    }
}
