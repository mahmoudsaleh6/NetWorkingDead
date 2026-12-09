// OWNER: Mahmoud
package com.csen503.metrics;

import com.csen503.core.SessionRegistry;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live counters and rates shown on the metrics page.
 * HOW: counters only grow (LongAdder = cheap when many threads add). Once per second we subtract
 * the previous totals from the current ones; that difference is the rate of the last second.
 */
public class DefaultMetrics implements Metrics {
    private static final Logger LOG = LoggerFactory.getLogger(DefaultMetrics.class);
    private static final int SAMPLES = 100;

    private final SessionRegistry registry;
    private final LongAdder msgsIn = new LongAdder();
    private final LongAdder msgsOut = new LongAdder();
    private final LongAdder bytesIn = new LongAdder();
    private final LongAdder bytesOut = new LongAdder();
    private final Deque<Long> processingNanos = new ArrayDeque<>(); // last 100 samples, guarded by itself
    private long[] previous = new long[4]; // used only by the timer thread
    private volatile double[] rates = new double[4]; // msgs in, msgs out, bytes in, bytes out
    private long ticks;

    public DefaultMetrics(SessionRegistry registry) {
        this.registry = registry;
        Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("metrics").factory())
                .scheduleAtFixedRate(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    private void tick() {
        try {
            long[] now = {msgsIn.sum(), msgsOut.sum(), bytesIn.sum(), bytesOut.sum()};
            double[] r = new double[4];
            for (int i = 0; i < 4; i++) r[i] = now[i] - previous[i];
            previous = now;
            rates = r;
            if (++ticks % 5 == 0) {
                MetricsSnapshot s = snapshot();
                LOG.info(String.format(Locale.ROOT, "METRICS active=%d in/s=%.1f out/s=%.1f avgProc=%.2fms",
                        s.activeConnections(), s.messagesInPerSec(), s.messagesOutPerSec(), s.avgProcessingMs()));
            }
        } catch (Exception e) {
            LOG.warn("metrics tick failed", e);
        }
    }

    @Override
    public void messageIn(int bytes) {
        msgsIn.increment();
        bytesIn.add(bytes);
    }

    @Override
    public void messageOut(int bytes) {
        msgsOut.increment();
        bytesOut.add(bytes);
    }

    @Override
    public void processingTime(long nanos) {
        synchronized (processingNanos) {
            processingNanos.addLast(nanos);
            if (processingNanos.size() > SAMPLES) processingNanos.removeFirst();
        }
    }

    @Override
    public MetricsSnapshot snapshot() {
        double avgMs;
        synchronized (processingNanos) {
            avgMs = processingNanos.stream().mapToLong(Long::longValue).average().orElse(0) / 1_000_000.0;
        }
        double[] r = rates;
        return new MetricsSnapshot(registry.activeCount(), msgsIn.sum(), r[0], r[1], r[2], r[3], avgMs);
    }
}
