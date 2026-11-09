package dev.testweaver.generated.utils;

import java.util.function.IntConsumer;

public final class Polling {
    private Polling() {}

    public static void untilAsserted(Check check, int intervalMs, int timeoutMs, int maxAttempts,
                                     IntConsumer recordAttempt) throws Exception {
        if (intervalMs < 1 || timeoutMs < 1 || maxAttempts < 1) throw new IllegalArgumentException("Invalid polling limits");
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        AssertionError last = null;
        for (int attempt = 1; attempt <= maxAttempts && System.nanoTime() < deadline; attempt++) {
            recordAttempt.accept(attempt);
            try { check.run(); return; }
            catch (AssertionError failure) { last = failure; }
            long remaining = (deadline - System.nanoTime()) / 1_000_000;
            if (attempt < maxAttempts && remaining > 0) Thread.sleep(Math.min(intervalMs, remaining));
        }
        throw new AssertionError("Polling did not satisfy the DB assertion", last);
    }

    @FunctionalInterface public interface Check { void run() throws Exception; }
}
