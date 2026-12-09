package com.csen503.reliability;

import com.csen503.metrics.Metrics;
import com.csen503.metrics.MetricsSnapshot;
import java.util.concurrent.atomic.AtomicInteger;

/** Fake Metrics for M2 unit tests. */
class FakeMetrics implements Metrics {
    final AtomicInteger inCount = new AtomicInteger();
    final AtomicInteger outCount = new AtomicInteger();
    final AtomicInteger processingSamples = new AtomicInteger();

    @Override
    public void messageIn(int bytes) {
        inCount.incrementAndGet();
    }

    @Override
    public void messageOut(int bytes) {
        outCount.incrementAndGet();
    }

    @Override
    public void processingTime(long nanos) {
        processingSamples.incrementAndGet();
    }

    @Override
    public MetricsSnapshot snapshot() {
        return new MetricsSnapshot(0, inCount.get(), 0, 0, 0, 0, 0);
    }
}
