package com.csen503.metrics;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class DefaultMetricsTest {
    @Test
    void ratesRiseAfterABurstAndFallBackToZero() throws Exception {
        DefaultMetrics m = new DefaultMetrics(new FakeRegistry());
        for (int i = 0; i < 20; i++) m.messageIn(100);
        m.processingTime(2_000_000);
        double peak = 0;
        for (int i = 0; i < 15; i++) {
            peak = Math.max(peak, m.snapshot().messagesInPerSec());
            Thread.sleep(100);
        }
        assertEquals(20, peak);
        Thread.sleep(1000);
        assertEquals(0, m.snapshot().messagesInPerSec());
        assertEquals(20, m.snapshot().totalMessagesIn());
        assertEquals(2.0, m.snapshot().avgProcessingMs(), 0.001);
    }
}
