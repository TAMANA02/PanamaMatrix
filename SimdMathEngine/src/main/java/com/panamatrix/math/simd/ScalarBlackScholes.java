package com.panamatrix.math.simd;

import static com.panamatrix.math.simd.PricingResults.Field.*;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import com.panamatrix.math.simd.PricingResults.Field;

/** Scalar reference. Input copies and array allocation happen once, before timing. */
public final class ScalarBlackScholes {
    private final float[] spot, strike, vol, rate, years;
    private final float[][] results;
    private static final double INV_SQRT_2PI = 1.0 / Math.sqrt(2.0 * Math.PI);

    public ScalarBlackScholes(OptionBatch input) {
        spot = input.spot().toArray(JAVA_FLOAT);
        strike = input.strike().toArray(JAVA_FLOAT);
        vol = input.volatility().toArray(JAVA_FLOAT);
        rate = input.rate().toArray(JAVA_FLOAT);
        years = input.years().toArray(JAVA_FLOAT);
        results = new float[Field.values().length][input.size()];
    }

    public float at(Field field, int index) {
        return results[field.ordinal()][index];
    }

    private static double density(double x) {
        return INV_SQRT_2PI * Math.exp(-0.5 * x * x);
    }

    private static double cdf(double x, double pdf) {
        double z = 1 / (1 + 0.2316419 * Math.abs(x));
        double tail = pdf * z * (0.319381530 + z * (-0.356563782
                + z * (1.781477937 + z * (-1.821255978 + z * 1.330274429))));
        return x < 0 ? tail : 1 - tail;
    }

    public void price() {
        for (int i = 0; i < spot.length; i++) {
            double s = spot[i], k = strike[i], v = vol[i], r = rate[i], t = years[i];
            double rootT = Math.sqrt(t);
            double discountedK = k * Math.exp(-r * t);
            double width = v * rootT;
            double call, put, delta, gamma, vega, callTheta, putTheta;
            if (width == 0) {
                double diff = s - discountedK;
                call = Math.max(diff, 0);
                put = Math.max(-diff, 0);
                delta = diff > 0 ? 1.0 : diff < 0 ? 0.0 : 0.5;
                gamma = 0;
                vega = diff == 0 ? s * INV_SQRT_2PI * rootT : 0;
                callTheta = t == 0 ? 0 : -r * discountedK * delta;
                putTheta = t == 0 ? 0 : r * discountedK * (1 - delta);
            } else {
                double d1 = (Math.log(s / k) + (r + 0.5 * v * v) * t) / width;
                double d2 = d1 - width;
                double pdf = density(d1);
                double n1 = cdf(d1, pdf);
                double n2 = cdf(d2, density(d2));
                call = Math.max(s * n1 - discountedK * n2, 0);
                put = Math.max(discountedK * (1 - n2) - s * (1 - n1), 0);
                delta = n1;
                gamma = pdf / (s * width);
                vega = s * pdf * rootT;
                double decay = -s * pdf * v / (2 * rootT);
                callTheta = decay - r * discountedK * n2;
                putTheta = decay + r * discountedK * (1 - n2);
            }
            results[CALL_PRICE.ordinal()][i] = (float) call;
            results[PUT_PRICE.ordinal()][i] = (float) put;
            results[CALL_DELTA.ordinal()][i] = (float) delta;
            results[PUT_DELTA.ordinal()][i] = (float) (delta - 1);
            results[GAMMA.ordinal()][i] = (float) gamma;
            results[VEGA.ordinal()][i] = (float) vega;
            results[CALL_THETA.ordinal()][i] = (float) callTheta;
            results[PUT_THETA.ordinal()][i] = (float) putTheta;
        }
    }
}
