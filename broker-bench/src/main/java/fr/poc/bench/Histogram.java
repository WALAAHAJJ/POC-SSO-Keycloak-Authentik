package fr.poc.bench;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/** Histogramme de latences en microsecondes, précision d'environ 1,5 %, utilisable entre threads. */
final class Histogram {

    private static final int SUB_BITS = 6;
    private final AtomicLongArray buckets = new AtomicLongArray(64 << SUB_BITS);
    private final AtomicLong count = new AtomicLong();
    private final AtomicLong max = new AtomicLong();

    void record(long micros) {
        long v = Math.max(0, micros);
        buckets.incrementAndGet(index(v));
        count.incrementAndGet();
        max.accumulateAndGet(v, Math::max);
    }

    private static int index(long v) {
        if (v < (1 << SUB_BITS)) {
            return (int) v;
        }
        int shift = 63 - Long.numberOfLeadingZeros(v) - SUB_BITS;
        return ((shift + 1) << SUB_BITS) + (int) ((v >>> shift) - (1 << SUB_BITS));
    }

    private static long value(int index) {
        if (index < (1 << SUB_BITS)) {
            return index;
        }
        int shift = (index >> SUB_BITS) - 1;
        return (long) ((1 << SUB_BITS) + (index & ((1 << SUB_BITS) - 1))) << shift;
    }

    /** Percentile (0-100) en millisecondes. */
    double percentileMs(double p) {
        long total = count.get();
        if (total == 0) {
            return 0;
        }
        long target = (long) Math.ceil(total * p / 100.0);
        long seen = 0;
        for (int i = 0; i < buckets.length(); i++) {
            seen += buckets.get(i);
            if (seen >= target) {
                return value(i) / 1000.0;
            }
        }
        return maxMs();
    }

    double maxMs() {
        return max.get() / 1000.0;
    }
}
