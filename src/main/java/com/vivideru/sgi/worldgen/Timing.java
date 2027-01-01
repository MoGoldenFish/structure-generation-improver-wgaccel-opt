package com.vivideru.sgi.worldgen;

import java.util.concurrent.atomic.LongAdder;

public final class Timing {
    private static final LongAdder[] NANOS = new LongAdder[Step.values().length];
    private static final LongAdder[] CALLS = new LongAdder[Step.values().length];
    private static final boolean ENABLED = Boolean.getBoolean("sgi.timing");

    private Timing() {
    }

    public static long start() {
        return ENABLED ? System.nanoTime() : 0L;
    }

    public static void stop(Step step, long start) {
        if (!ENABLED) {
            return;
        }
        int idx = step.ordinal();
        NANOS[idx].add(System.nanoTime() - start);
        CALLS[idx].increment();
    }

    public static String report() {
        StringBuilder sb = new StringBuilder();
        for (Step step : Step.values()) {
            long calls = CALLS[step.ordinal()].sum();
            double ms = (double) NANOS[step.ordinal()].sum() / 1_000_000.0;
            sb.append(String.format("%s: %d calls, %.0f ms total, %.3f ms/call; ",
                    step, calls, ms, calls == 0L ? 0.0 : ms / (double) calls));
        }
        return sb.toString();
    }

    static {
        for (int i = 0; i < NANOS.length; ++i) {
            NANOS[i] = new LongAdder();
            CALLS[i] = new LongAdder();
        }
    }

    public enum Step {
        NATURAL_HEIGHT,
        PLAN,
        EXPAND_REFERENCES,
        SHAPER_SETUP;
    }
}
