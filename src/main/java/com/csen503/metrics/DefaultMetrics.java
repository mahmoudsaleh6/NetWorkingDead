// OWNER: Mahmoud
package com.csen503.metrics;

import com.csen503.core.SessionRegistry;

/** Live counters and rates shown on the metrics page. */
public class DefaultMetrics implements Metrics {
    private final SessionRegistry registry;

    public DefaultMetrics(SessionRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void messageIn(int bytes) {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public void messageOut(int bytes) {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public void processingTime(long nanos) {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public MetricsSnapshot snapshot() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }
}
