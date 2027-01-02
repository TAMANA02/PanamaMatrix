package com.panamatrix.math.simd;

import static com.panamatrix.math.simd.PricingResults.Field.*;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import com.panamatrix.math.simd.PricingResults.Field;
import processing.vector.ProcessedData;
import processing.vector.VectorProcessor;
import storage.numeric.MarketDataBatch;
import storage.numeric.OffHeapFloatStorage;

/** Eclipse entry point. Demo data only. No external market connection. */
public final class Module2Demo {
    private static final int WARMUPS = 50, ROUNDS = 21;
    private static final Field[] FIELDS = Field.values();
    private static volatile double sink;

    private Module2Demo() {}

    public static void main(String[] args) {
        int n = args.length == 0 ? 100_003 : Integer.parseInt(args[0]);
        if (n < 1 || n > 1_000_000) {
            throw new IllegalArgumentException("Choose 1 to 1000000 demo options");
        }
        try (Arena arena = Arena.ofConfined()) {
            OptionBatch input = sampleBatch(arena, n);
            PricingResults output = new PricingResults(arena, input);
            ScalarBlackScholes scalar = new ScalarBlackScholes(input);
            scalar.price();
            SimdBlackScholes.price(input, output);
            int lanes = SimdBlackScholes.SPECIES.length();
            System.out.printf(Locale.ROOT, "%nModule 2 | %d rows | %d lanes | full vectors = %d | tail rows = %d%n",
                    n, lanes, n / lanes, n % lanes);
            System.out.println("First option: S=100, K=100, volatility=20%, rate=5%, years=1");
            for (Field field : FIELDS) {
                System.out.printf(Locale.ROOT, "  %-12s %12.6f%n", field, output.at(field, 0));
            }
            double worst = verify(scalar, output);
            System.out.printf(Locale.ROOT, "PASS | %d rows x %d fields | max absolute difference %.8g%n",
                    n, FIELDS.length, worst);
            if (n >= 10_000) {
                benchmark(input, output, scalar);
            } else {
                System.out.println("Small demo only. Use at least 10000 rows for timing.");
            }
        }
    }

    static OptionBatch sampleBatch(Arena arena, int n) {
        // Use Module 1's storage layout (32 bytes per tick) with a small local arena.
        // Reserve headroom so the demo never overwrites its input while pricing.
        var storage = new OffHeapFloatStorage(arena.allocate(32L * (n + n / 10 + 1), 64));
        long bytes = (long) n * Float.BYTES;
        MemorySegment strike = arena.allocate(bytes, 64);
        MemorySegment vol = arena.allocate(bytes, 64);
        MemorySegment rate = arena.allocate(bytes, 64);
        MemorySegment years = arena.allocate(bytes, 64);
        Random random = new Random(2026);
        for (int i = 0; i < n; i++) {
            float s = i == 0 ? 100f : 60f + 100f * random.nextFloat();
            storage.insert(i, s - 0.125f, s + 0.125f, 1L, 1L);
            strike.setAtIndex(JAVA_FLOAT, i, i == 0 ? 100f : 60f + 100f * random.nextFloat());
            vol.setAtIndex(JAVA_FLOAT, i, i == 0 ? 0.20f : 0.08f + 0.55f * random.nextFloat());
            rate.setAtIndex(JAVA_FLOAT, i, i == 0 ? 0.05f : -0.02f + 0.10f * random.nextFloat());
            years.setAtIndex(JAVA_FLOAT, i, i == 0 ? 1f : 0.02f + 2.98f * random.nextFloat());
        }
        MarketDataBatch ticks = storage.readContiguousBatch(0, n).orElseThrow();
        ProcessedData data = new VectorProcessor().process(ticks,
                arena.allocate(bytes, 64), arena.allocate(bytes, 64));
        return OptionBatch.fromMidPrices(data, strike, vol, rate, years);
    }

    /** Check every output. Reject NaNs explicitly because NaN > tolerance is false. */
    static double verify(ScalarBlackScholes scalar, PricingResults out) {
        double maxError = 0;
        for (Field field : FIELDS) {
            for (int i = 0; i < out.size(); i++) {
                float expected = scalar.at(field, i);
                float actual = out.at(field, i);
                double error = Math.abs((double) expected - actual);
                double absolute = switch (field) {
                    case CALL_DELTA, PUT_DELTA, GAMMA -> 0.000005;
                    default -> 0.0001;
                };
                if (!Double.isFinite(error) || error > absolute + 0.00005 * Math.abs(expected)) {
                    throw new AssertionError(field + " at row " + i
                            + " scalar=" + expected + " SIMD=" + actual);
                }
                maxError = Math.max(maxError, error);
            }
        }
        return maxError;
    }

    private static void benchmark(OptionBatch input, PricingResults out, ScalarBlackScholes scalar) {
        Runnable baseline = scalar::price;
        Runnable vector = () -> SimdBlackScholes.price(input, out);
        for (int i = 0; i < WARMUPS; i++) {
            baseline.run();
            vector.run();
        }
        long[] scalarTimes = new long[ROUNDS], vectorTimes = new long[ROUNDS];
        for (int i = 0; i < ROUNDS; i++) {
            if ((i & 1) == 0) {
                scalarTimes[i] = timed(baseline);
                vectorTimes[i] = timed(vector);
            } else {
                vectorTimes[i] = timed(vector);
                scalarTimes[i] = timed(baseline);
            }
            // Read results outside the timed sections.
            int index = (i * 997) % input.size();
            sink = scalar.at(CALL_PRICE, index) + out.at(CALL_PRICE, index);
        }
        verify(scalar, out);
        Arrays.sort(scalarTimes);
        Arrays.sort(vectorTimes);
        double scalarMs = scalarTimes[ROUNDS / 2] / 1e6;
        double simdMs = vectorTimes[ROUNDS / 2] / 1e6;
        System.out.printf(Locale.ROOT, "Pricing only | %d warmups | median of %d runs%n", WARMUPS, ROUNDS);
        System.out.printf(Locale.ROOT, "Scalar %.3f ms | SIMD %.3f ms | speedup %.2fx%n",
                scalarMs, simdMs, scalarMs / simdMs);
    }

    private static long timed(Runnable kernel) {
        long begin = System.nanoTime();
        kernel.run();
        return System.nanoTime() - begin;
    }
}
