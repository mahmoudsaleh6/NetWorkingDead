package com.csen503.core;

import com.csen503.metrics.Metrics;
import com.csen503.metrics.MetricsSnapshot;

class FakeMetrics implements Metrics {
    public void messageIn(int bytes) { }
    public void messageOut(int bytes) { }
    public void processingTime(long nanos) { }
    public MetricsSnapshot snapshot() { return null; }
}
