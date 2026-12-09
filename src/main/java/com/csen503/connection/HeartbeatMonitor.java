// OWNER: Mahmoud
package com.csen503.connection;

import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import com.csen503.model.Message;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pings every session and closes the ones that went silent.
 * WHY: a phone entering airplane mode never sends a TCP FIN, so its socket looks open for minutes
 * ("half-open TCP"). Only an application-level heartbeat notices within seconds.
 * Clients answer with PONG (Protocol A) or POST /api/b/ping (Protocol B); any inbound frame calls touch().
 * Worst case: 8 s timeout + 1 s check interval = about 9 s, under the 10 s limit.
 */
public class HeartbeatMonitor {
    public static final long PING_INTERVAL_MS = 3000;
    public static final long TIMEOUT_MS = 8000;
    public static final long CHECK_INTERVAL_MS = 1000;

    private static final Logger LOG = LoggerFactory.getLogger(HeartbeatMonitor.class);
    private final SessionRegistry registry;
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("heartbeat").factory());

    public HeartbeatMonitor(SessionRegistry registry) {
        this.registry = registry;
    }

    public void start() {
        timer.scheduleAtFixedRate(this::pingAll, PING_INTERVAL_MS, PING_INTERVAL_MS, TimeUnit.MILLISECONDS);
        timer.scheduleAtFixedRate(this::closeSilent, CHECK_INTERVAL_MS, CHECK_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    public void stop() {
        timer.shutdownNow();
    }

    // try/catch: an exception escaping a scheduled task would silently cancel it forever.
    private void pingAll() {
        try {
            registry.all().forEach(s -> s.send(Message.ping()));
        } catch (Exception e) {
            LOG.warn("ping failed", e);
        }
    }

    private void closeSilent() {
        try {
            long now = System.currentTimeMillis();
            for (ClientSession s : registry.all()) {
                if (now - s.lastSeenMs() > TIMEOUT_MS) {
                    LOG.info("TIMEOUT user={} sid={}", s.userId(), s.id());
                    s.close();
                    // If the socket died in the middle of login, close() ran BEFORE register(); remove that leftover.
                    registry.unregister(s);
                }
            }
        } catch (Exception e) {
            LOG.warn("timeout check failed", e);
        }
    }
}
