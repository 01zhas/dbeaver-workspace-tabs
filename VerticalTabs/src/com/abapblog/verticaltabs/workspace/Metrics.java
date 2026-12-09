package com.abapblog.verticaltabs.workspace;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory timing samples (nanoseconds) for the UI hot paths, used by the benchmark
 * tests. Holds numbers only: no names, no SQL, nothing is written anywhere.
 */
public final class Metrics {
	private static final int CAP = 4096;
	private static final Map<String, long[]> SAMPLES = new ConcurrentHashMap<>();
	private static final Map<String, Integer> COUNT = new ConcurrentHashMap<>();

	private Metrics() {
	}

	public static void record(String name, long nanos) {
		long[] ring = SAMPLES.computeIfAbsent(name, k -> new long[CAP]);
		synchronized (ring) {
			int n = COUNT.merge(name, 1, Integer::sum);
			ring[(n - 1) % CAP] = nanos;
		}
	}

	public static void reset() {
		SAMPLES.clear();
		COUNT.clear();
	}

	public static int count(String name) {
		return COUNT.getOrDefault(name, 0);
	}

	/** Percentile in milliseconds (0..100), or -1 without samples. */
	public static double percentileMs(String name, double p) {
		long[] ring = SAMPLES.get(name);
		if (ring == null) {
			return -1;
		}
		long[] copy;
		synchronized (ring) {
			copy = Arrays.copyOf(ring, Math.min(COUNT.getOrDefault(name, 0), CAP));
		}
		if (copy.length == 0) {
			return -1;
		}
		Arrays.sort(copy);
		int idx = (int) Math.min(copy.length - 1, Math.ceil(p / 100.0 * copy.length) - 1);
		return copy[Math.max(0, idx)] / 1_000_000.0;
	}
}
