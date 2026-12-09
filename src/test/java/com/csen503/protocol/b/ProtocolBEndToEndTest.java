package com.csen503.protocol.b;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.csen503.app.Config;
import com.csen503.app.ServerApp;
import com.csen503.metrics.MetricsSnapshot;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import com.csen503.tools.ChatClient;
import com.google.gson.Gson;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M2-CP6 full end-to-end verification against the merged ServerApp (M1 + M2 + M3 + M4):
 * - Cross-protocol A <-> B chat (both protocols share one core).
 * - Protocol B recipient offline (1..10 sent) -> reconnect -> exact 1..10 with no gaps or duplicates.
 * - Group chat and SQLite persistence across server restart.
 * - Closing a Protocol B client drops GET /metrics activeConnections by 1 within <= 10 s.
 */
@Tag("integration")
class ProtocolBEndToEndTest {
    private static final Gson GSON = new Gson();

    @TempDir
    Path tempDir;

    private ServerApp server;
    private String baseUrl;
    private HttpClient http;

    @BeforeEach
    void startServer() {
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        startServerOn(tempDir.resolve("cp6.db"));
    }

    private void startServerOn(Path db) {
        server = new ServerApp(new Config(0, Set.of("A", "B"), "sqlite", db.toString()));
        server.start();
        baseUrl = "http://127.0.0.1:" + server.port();
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop();
        if (http != null) http.close();
    }

    private MetricsSnapshot fetchMetrics() throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/metrics"))
                .timeout(Duration.ofSeconds(5)).GET().build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, res.statusCode());
        return GSON.fromJson(res.body(), MetricsSnapshot.class);
    }

    private static void awaitUntil(BooleanSupplierWithThrows cond, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (cond.get()) return;
            Thread.sleep(50);
        }
        assertTrue(cond.get(), "condition not met within " + timeoutMs + " ms");
    }

    @FunctionalInterface
    interface BooleanSupplierWithThrows {
        boolean get() throws Exception;
    }

    @Test
    void fullMergedProtocolBOfflineSyncCrossProtocolABAndMetricsTimeout() throws Exception {
        try (ChatClient aliceB = new ChatClient(baseUrl, "B");
             ChatClient bobB = new ChatClient(baseUrl, "B");
             ChatClient carolA = new ChatClient(baseUrl, "A")) {

            aliceB.register("alice", "pass123");
            bobB.register("bob", "pass123");
            carolA.register("carol", "pass123");
            awaitUntil(() -> fetchMetrics().activeConnections() == 3, 5000);

            // 1. Cross-protocol A <-> B chat (both directions)
            aliceB.sendTo("carol", "from-B-to-A");
            carolA.sendTo("bob", "from-A-to-B");
            awaitUntil(() -> carolA.received().stream().anyMatch(m -> "from-B-to-A".equals(m.body()))
                    && bobB.received().stream().anyMatch(m -> "from-A-to-B".equals(m.body())), 5000);

            // 2. Recipient on Protocol B goes offline; sender sends 1..10
            bobB.disconnectAbruptly();
            for (int i = 1; i <= 10; i++) {
                aliceB.sendTo("bob", "offline-" + i);
            }
            awaitUntil(() -> aliceB.pendingCount() == 0, 5000);

            // 3. Recipient reconnects on Protocol B -> receives exact 1..10 with zero gaps/duplicates
            bobB.reconnect();
            awaitUntil(() -> bobB.received().size() == 11, 5000);
            List<String> bodies = bobB.received().stream().map(Message::body).toList();
            assertEquals("from-A-to-B", bodies.get(0));
            for (int i = 1; i <= 10; i++) {
                assertEquals("offline-" + i, bodies.get(i));
            }
            List<Long> seqs = bobB.received().stream().map(Message::serverSeq).toList();
            for (int i = 1; i < seqs.size(); i++) {
                assertTrue(seqs.get(i) > seqs.get(i - 1), "non-increasing serverSeq: " + seqs);
            }

            // 4. Cross-protocol group chat (A + B members together)
            aliceB.createGroup("team1", List.of("bob", "carol"));
            awaitUntil(() -> carolA.received().stream()
                    .anyMatch(m -> MessageType.GROUP_INFO.equals(m.type()) && "team1".equals(m.groupId())), 5000);
            carolA.sendToGroup("team1", "hello-from-A-group");
            awaitUntil(() -> bobB.received().stream()
                    .anyMatch(m -> "hello-from-A-group".equals(m.body())), 5000);

            // 5. Closing a Protocol B client drops /metrics activeConnections by 1 within <= 10 s
            awaitUntil(() -> fetchMetrics().activeConnections() == 3, 5000);
            bobB.close();
            awaitUntil(() -> fetchMetrics().activeConnections() == 2, 10_000);
        }

        // 6. Restart ServerApp on the same SQLite DB: fresh Protocol B device syncs full history
        server.stop();
        startServerOn(tempDir.resolve("cp6.db"));

        try (ChatClient bobNewDevice = new ChatClient(baseUrl, "B")) {
            bobNewDevice.login("bob", "pass123");
            // 1 (from-A-to-B) + 10 (offline 1..10) + 1 (GROUP_INFO) + 1 (hello-from-A-group) = 13
            assertEquals(13, bobNewDevice.received().size());
        }
    }
}
