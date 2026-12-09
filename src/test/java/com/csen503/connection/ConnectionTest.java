package com.csen503.connection;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class ConnectionTest {
    private final DefaultSessionRegistry registry = new DefaultSessionRegistry();

    @Test
    void countStaysCorrectWith100Threads() {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 100; i++) {
                boolean stays = i % 2 == 0;
                FakeSession s = new FakeSession("user" + i % 5);
                pool.execute(() -> {
                    registry.register(s);
                    if (!stays) registry.unregister(s);
                });
            }
        }
        assertEquals(50, registry.activeCount());
    }

    @Test
    void oneUserTwoDevicesAndUnknownSession() {
        FakeSession phone = new FakeSession("alice");
        registry.register(phone);
        registry.register(new FakeSession("alice"));
        assertEquals(2, registry.sessionsFor("alice").size());
        registry.unregister(phone);
        registry.unregister(phone);
        registry.unregister(new FakeSession("nobody"));
        assertEquals(1, registry.activeCount());
    }

    @Test
    void heartbeatClosesOnlySilentSessions() throws Exception {
        FakeSession silent = new FakeSession("silent");
        FakeSession alive = new FakeSession("alive");
        registry.register(silent);
        registry.register(alive);
        HeartbeatMonitor hb = new HeartbeatMonitor(registry);
        hb.start();
        for (int i = 0; i < 95 && !silent.closed; i++) {
            alive.touch();
            Thread.sleep(100);
        }
        hb.stop();
        assertTrue(silent.closed, "closed within 9.5 s");
        assertFalse(alive.closed);
        assertFalse(alive.sent.isEmpty(), "got PINGs");
    }
}
