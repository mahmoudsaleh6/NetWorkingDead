package com.csen503.protocol.b;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.csen503.auth.DefaultAuthService;
import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import com.csen503.groups.DefaultGroupService;
import com.csen503.metrics.Metrics;
import com.csen503.metrics.MetricsSnapshot;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import com.csen503.reliability.DefaultReliabilityEngine;
import com.csen503.reliability.InboundDispatcher;
import com.csen503.routing.DefaultMessageRouter;
import com.csen503.storage.SqliteMessageStore;
import com.csen503.tools.ChatClient;
import io.javalin.Javalin;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M2-CP6 end-to-end verification of Protocol B wiring M2 (DefaultReliabilityEngine, InboundDispatcher,
 * SseSession, RestSseAdapter) with M3 (ChatClient, DefaultMessageRouter, DefaultGroupService) and
 * M4 (SqliteMessageStore, DefaultAuthService, MessageValidator).
 */
@Tag("integration")
class ProtocolBEndToEndTest {

    @TempDir
    Path tempDir;

    private SqliteMessageStore store;
    private SimpleRegistry registry;
    private Javalin app;
    private String baseUrl;

    @BeforeEach
    void startServer() {
        Path db = tempDir.resolve("cp6.db");
        store = new SqliteMessageStore(db.toString());
        startOnStore(store);
    }

    private void startOnStore(SqliteMessageStore s) {
        DefaultAuthService auth = new DefaultAuthService(s);
        registry = new SimpleRegistry();
        Metrics metrics = new NoopMetrics();
        DefaultGroupService groups = new DefaultGroupService(s, auth);
        DefaultMessageRouter router = new DefaultMessageRouter(registry, groups);
        DefaultReliabilityEngine engine = new DefaultReliabilityEngine(s);
        InboundDispatcher dispatcher = new InboundDispatcher(engine, router, groups, auth, registry, metrics);

        app = Javalin.create();
        new RestSseAdapter(auth, dispatcher, registry, metrics).register(app);
        app.start(0);
        baseUrl = "http://127.0.0.1:" + app.port();
    }

    @AfterEach
    void stopServer() {
        if (app != null) app.stop();
        if (store != null) store.close();
    }

    private static void awaitUntil(BooleanSupplierWithThrows cond, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (cond.get()) return;
            Thread.sleep(25);
        }
        assertTrue(cond.get(), "condition not met within " + timeoutMs + " ms");
    }

    @FunctionalInterface
    interface BooleanSupplierWithThrows {
        boolean get() throws Exception;
    }

    @Test
    void protocolBOfflineReconnectZeroLossZeroDuplicatesAndGroupSync() throws Exception {
        try (ChatClient alice = new ChatClient(baseUrl, "B");
             ChatClient bob = new ChatClient(baseUrl, "B");
             ChatClient carol = new ChatClient(baseUrl, "B")) {

            alice.register("alice", "pass123");
            bob.register("bob", "pass123");
            carol.register("carol", "pass123");

            // 1. Live 1-on-1 message
            alice.sendTo("bob", "live-0");
            awaitUntil(() -> bob.received().size() == 1 && alice.pendingCount() == 0, 5000);
            assertEquals("live-0", bob.received().get(0).body());

            // 2. Recipient goes offline (airplane mode); sender sends 1..10
            bob.disconnectAbruptly();
            for (int i = 1; i <= 10; i++) {
                alice.sendTo("bob", "offline-" + i);
            }
            awaitUntil(() -> alice.pendingCount() == 0, 5000);

            // 3. Recipient reconnects: automatically receives 1..10 with no gaps or duplicates
            bob.reconnect();
            awaitUntil(() -> bob.received().size() == 11, 5000);
            List<String> bodies = bob.received().stream().map(Message::body).toList();
            assertEquals("live-0", bodies.get(0));
            for (int i = 1; i <= 10; i++) {
                assertEquals("offline-" + i, bodies.get(i));
            }
            // Verify strictly increasing serverSeq with no duplicates
            List<Long> seqs = bob.received().stream().map(Message::serverSeq).toList();
            for (int i = 1; i < seqs.size(); i++) {
                assertTrue(seqs.get(i) > seqs.get(i - 1), "non-increasing serverSeq: " + seqs);
            }

            // 4. Group chat over Protocol B
            alice.createGroup("team1", List.of("bob", "carol"));
            awaitUntil(() -> carol.received().stream()
                    .anyMatch(m -> MessageType.GROUP_INFO.equals(m.type()) && "team1".equals(m.groupId())), 5000);
            carol.sendToGroup("team1", "hello team");
            awaitUntil(() -> bob.received().stream().anyMatch(m -> "hello team".equals(m.body())), 5000);
        }

        // 5. Restart server on the same SQLite DB: fresh device logs in and syncs full history
        app.stop();
        store.close();
        store = new SqliteMessageStore(tempDir.resolve("cp6.db").toString());
        startOnStore(store);

        try (ChatClient bobNewDevice = new ChatClient(baseUrl, "B")) {
            bobNewDevice.login("bob", "pass123");
            // 1 live + 10 offline + 1 GROUP_INFO + 1 group chat = 13 stored messages visible to bob
            assertEquals(13, bobNewDevice.received().size());
        }
    }

    private static final class SimpleRegistry implements SessionRegistry {
        private final List<ClientSession> list = new CopyOnWriteArrayList<>();

        @Override
        public void register(ClientSession s) {
            if (!list.contains(s)) list.add(s);
        }

        @Override
        public void unregister(ClientSession s) {
            list.remove(s);
        }

        @Override
        public List<ClientSession> sessionsFor(String userId) {
            return list.stream().filter(s -> userId.equals(s.userId())).toList();
        }

        @Override
        public List<ClientSession> all() {
            return List.copyOf(list);
        }

        @Override
        public int activeCount() {
            return list.size();
        }
    }

    private static final class NoopMetrics implements Metrics {
        @Override
        public void messageIn(int bytes) {}
        @Override
        public void messageOut(int bytes) {}
        @Override
        public void processingTime(long nanos) {}
        @Override
        public MetricsSnapshot snapshot() {
            return new MetricsSnapshot(0, 0, 0, 0, 0, 0, 0);
        }
    }
}
