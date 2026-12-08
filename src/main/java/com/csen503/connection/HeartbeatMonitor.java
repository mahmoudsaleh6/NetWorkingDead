// OWNER: Mahmoud
package com.csen503.connection;

import com.csen503.core.SessionRegistry;

/** Pings every session and closes the ones that went silent. */
public class HeartbeatMonitor {
    private final SessionRegistry registry;
    public static final long PING_INTERVAL_MS = 3000;
    public static final long TIMEOUT_MS = 8000;
    public static final long CHECK_INTERVAL_MS = 1000;

    public HeartbeatMonitor(SessionRegistry registry) {
        this.registry = registry;
    }

    public void start() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    public void stop() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }
}
