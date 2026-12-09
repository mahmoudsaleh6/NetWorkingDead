package com.csen503.protocol.b;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.csen503.auth.AuthService;
import com.csen503.codec.JsonCodec;
import com.csen503.core.ChatException;
import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import com.csen503.groups.GroupService;
import com.csen503.metrics.Metrics;
import com.csen503.metrics.MetricsSnapshot;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import com.csen503.reliability.DefaultReliabilityEngine;
import com.csen503.reliability.InboundDispatcher;
import com.csen503.routing.MessageRouter;
import com.csen503.storage.MessageStore;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.javalin.Javalin;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RestSseAdapterTest {

    private Javalin app;
    private int port;
    private HttpClient http;
    private FakeAuthService auth;
    private FakeRegistry registry;
    private FakeMetrics metrics;
    private FakeMessageStore store;

    @BeforeEach
    void setUp() {
        store = new FakeMessageStore();
        auth = new FakeAuthService();
        registry = new FakeRegistry();
        metrics = new FakeMetrics();
        FakeGroupService groups = new FakeGroupService();
        FakeRouter router = new FakeRouter(registry, groups);
        DefaultReliabilityEngine engine = new DefaultReliabilityEngine(store);
        InboundDispatcher dispatcher = new InboundDispatcher(engine, router, groups, auth, registry, metrics);

        RestSseAdapter adapter = new RestSseAdapter(auth, dispatcher, registry, metrics);
        assertEquals("B", adapter.name());

        app = Javalin.create();
        adapter.register(app);
        app.start(0);
        port = app.port();
        http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    @AfterEach
    void tearDown() {
        if (app != null) {
            app.stop();
        }
        if (http != null) {
            http.close();
        }
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    private HttpResponse<String> postJson(String path, String json) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl() + path))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private record SseEvent(String event, String id, Message message) {}

    /** Helper that reads SSE frames on a daemon thread into a queue for assertions. */
    private static final class SseReader implements AutoCloseable {
        private final HttpClient client;
        final BlockingQueue<SseEvent> events = new LinkedBlockingQueue<>();
        volatile boolean eof;

        SseReader(String url, String lastEventIdHeader) {
            this.client = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            Thread.ofVirtual().start(() -> {
                try {
                    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                            .header("Accept", "text/event-stream");
                    if (lastEventIdHeader != null) {
                        b.header("Last-Event-ID", lastEventIdHeader);
                    }
                    HttpResponse<InputStream> res = client.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(res.body(), StandardCharsets.UTF_8))) {
                        String ev = null;
                        String id = null;
                        String data = null;
                        String line;
                        while ((line = br.readLine()) != null) {
                            if (line.startsWith("event:")) {
                                ev = line.substring(6).strip();
                            } else if (line.startsWith("id:")) {
                                id = line.substring(3).strip();
                            } else if (line.startsWith("data:")) {
                                data = line.substring(5).strip();
                            } else if (line.isEmpty() && data != null) {
                                events.add(new SseEvent(ev, id, JsonCodec.decode(data)));
                                ev = null;
                                id = null;
                                data = null;
                            }
                        }
                    }
                } catch (Exception ignored) {
                    // closed
                } finally {
                    eof = true;
                }
            });
        }

        SseEvent next() throws InterruptedException {
            return events.poll(5, TimeUnit.SECONDS);
        }

        @Override
        public void close() {
            client.shutdownNow();
        }
    }

    @Test
    void registerAndLoginWithPasswordAndToken() throws Exception {
        HttpResponse<String> reg = postJson("/api/b/register",
                "{\"type\":\"REGISTER\",\"username\":\"alice\",\"password\":\"pass123\"}");
        assertEquals(200, reg.statusCode());
        Message regMsg = JsonCodec.decode(reg.body());
        assertEquals(MessageType.LOGIN_OK, regMsg.type());
        assertEquals("alice", regMsg.username());
        String tok = regMsg.token();

        // Duplicate registration -> 400 ERROR
        HttpResponse<String> dup = postJson("/api/b/register",
                "{\"type\":\"REGISTER\",\"username\":\"alice\",\"password\":\"pass123\"}");
        assertEquals(400, dup.statusCode());
        assertEquals(MessageType.ERROR, JsonCodec.decode(dup.body()).type());

        // Login with password -> 200 LOGIN_OK
        HttpResponse<String> loginPw = postJson("/api/b/login",
                "{\"type\":\"LOGIN\",\"username\":\"alice\",\"password\":\"pass123\"}");
        assertEquals(200, loginPw.statusCode());
        assertEquals("alice", JsonCodec.decode(loginPw.body()).username());

        // Login with valid token -> 200 LOGIN_OK
        HttpResponse<String> loginTok = postJson("/api/b/login",
                "{\"type\":\"LOGIN\",\"token\":\"" + tok + "\"}");
        assertEquals(200, loginTok.statusCode());
        assertEquals("alice", JsonCodec.decode(loginTok.body()).username());

        // Login with wrong password -> 401 ERROR
        HttpResponse<String> badPw = postJson("/api/b/login",
                "{\"type\":\"LOGIN\",\"username\":\"alice\",\"password\":\"wrong\"}");
        assertEquals(401, badPw.statusCode());
        assertEquals(MessageType.ERROR, JsonCodec.decode(badPw.body()).type());

        // Login with unknown token -> 401 ERROR
        HttpResponse<String> badTok = postJson("/api/b/login",
                "{\"type\":\"LOGIN\",\"token\":\"unknown-tok\"}");
        assertEquals(401, badTok.statusCode());
        assertEquals(MessageType.ERROR, JsonCodec.decode(badTok.body()).type());
    }

    @Test
    void invalidTokenOnStreamSendsErrorAndCloses() throws Exception {
        try (SseReader reader = new SseReader(baseUrl() + "/api/b/stream?token=bad&sid=s1&lastSeq=0", null)) {
            SseEvent ev = reader.next();
            assertEquals("message", ev.event());
            assertNull(ev.id());
            assertEquals(MessageType.ERROR, ev.message().type());
            // Stream must close right after the ERROR event.
            long deadline = System.currentTimeMillis() + 3000;
            while (!reader.eof && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertTrue(reader.eof, "stream should reach EOF after invalid-token ERROR");
        }
    }

    @Test
    void reconnectWithSameSidReplacesStaleSessionAndHandlesBadInputs() throws Exception {
        String aliceTok = JsonCodec.decode(postJson("/api/b/register",
                "{\"type\":\"REGISTER\",\"username\":\"alice\",\"password\":\"pass123\"}").body()).token();
        String bobTok = JsonCodec.decode(postJson("/api/b/register",
                "{\"type\":\"REGISTER\",\"username\":\"bob\",\"password\":\"pass123\"}").body()).token();

        // /send with unknown recipient -> 400 ERROR; malformed JSON -> 400 ERROR
        assertEquals(400, postJson("/api/b/send",
                "{\"type\":\"CHAT\",\"msgId\":\"alice-1-1\",\"to\":\"ghost\",\"body\":\"hi\",\"timestampMs\":1,\"token\":\""
                        + aliceTok + "\"}").statusCode());
        assertEquals(400, postJson("/api/b/send", "not-json").statusCode());

        // Blank sid gets UUID fallback; non-numeric Last-Event-ID falls back to query lastSeq
        try (SseReader blankSid = new SseReader(
                baseUrl() + "/api/b/stream?token=" + aliceTok + "&sid=&lastSeq=0", "not-a-number")) {
            SseEvent sync = blankSid.next();
            assertEquals(MessageType.SYNC_BATCH, sync.message().type());
            assertEquals(1, registry.sessionsFor("alice").size());
            assertTrue(!registry.sessionsFor("alice").get(0).id().isBlank());
        }

        // Reconnect with the exact SAME sid while previous stream is still open (ChatClient / EventSource reconnect)
        try (SseReader first = new SseReader(
                baseUrl() + "/api/b/stream?token=" + bobTok + "&sid=same-sid&lastSeq=0", null)) {
            assertEquals(MessageType.SYNC_BATCH, first.next().message().type());
            ClientSession oldSession = registry.sessionsFor("bob").get(0);

            try (SseReader second = new SseReader(
                    baseUrl() + "/api/b/stream?token=" + bobTok + "&sid=same-sid&lastSeq=0", null)) {
                assertEquals(MessageType.SYNC_BATCH, second.next().message().type());

                List<ClientSession> bobSessions = registry.sessionsFor("bob");
                assertEquals(1, bobSessions.size(), "stale session with same sid must be replaced");
                ClientSession freshSession = bobSessions.get(0);
                assertTrue(freshSession != oldSession, "fresh session must replace stale session");

                long beforeTouch = freshSession.lastSeenMs();
                Thread.sleep(25);
                HttpResponse<String> ping = postJson("/api/b/ping",
                        "{\"type\":\"PONG\",\"token\":\"" + bobTok + "\",\"sid\":\"same-sid\"}");
                assertEquals(200, ping.statusCode());
                assertTrue(freshSession.lastSeenMs() >= beforeTouch);
            }
        }
    }

    @Test
    void sendReceivePingAndLastEventIdResume() throws Exception {
        String aliceTok = JsonCodec.decode(postJson("/api/b/register",
                "{\"type\":\"REGISTER\",\"username\":\"alice\",\"password\":\"pass123\"}").body()).token();
        String bobTok = JsonCodec.decode(postJson("/api/b/register",
                "{\"type\":\"REGISTER\",\"username\":\"bob\",\"password\":\"pass123\"}").body()).token();

        // Ping before stream is open -> 404 ERROR
        HttpResponse<String> ping404 = postJson("/api/b/ping",
                "{\"type\":\"PONG\",\"token\":\"" + bobTok + "\",\"sid\":\"bob-s1\"}");
        assertEquals(404, ping404.statusCode());

        // Bad token on /send and /ping -> 401 ERROR
        assertEquals(401, postJson("/api/b/send",
                "{\"type\":\"CHAT\",\"msgId\":\"alice-1-1\",\"to\":\"bob\",\"body\":\"x\",\"timestampMs\":1,\"token\":\"bad\"}")
                .statusCode());
        assertEquals(401, postJson("/api/b/ping",
                "{\"type\":\"PONG\",\"token\":\"bad\",\"sid\":\"bob-s1\"}").statusCode());

        String trickyBody = "مرحبا\n\"x\" | {}";
        try (SseReader bobStream = new SseReader(
                baseUrl() + "/api/b/stream?token=" + bobTok + "&sid=bob-s1&lastSeq=0", null)) {
            // 1. Initial empty SYNC_BATCH (no event id)
            SseEvent sync = bobStream.next();
            assertEquals("message", sync.event());
            assertNull(sync.id());
            assertEquals(MessageType.SYNC_BATCH, sync.message().type());
            assertTrue(sync.message().messages().isEmpty());

            // 2. Ping now succeeds (200 PONG) and touches bob's session
            HttpResponse<String> pingOk = postJson("/api/b/ping",
                    "{\"type\":\"PONG\",\"token\":\"" + bobTok + "\",\"sid\":\"bob-s1\"}");
            assertEquals(200, pingOk.statusCode());
            assertEquals(MessageType.PONG, JsonCodec.decode(pingOk.body()).type());

            // 3. Alice sends a UTF-8 + newline message via POST /api/b/send -> 200 ACK
            Message chat1 = new Message(MessageType.CHAT, "alice-1-1", 0L, null, "bob", null,
                    trickyBody, System.currentTimeMillis(), null, null, aliceTok, 0L, null, null, null);
            JsonObject sendJson = JsonParser.parseString(JsonCodec.encode(chat1)).getAsJsonObject();
            sendJson.addProperty("sid", "alice-s1");
            HttpResponse<String> ackRes = postJson("/api/b/send", sendJson.toString());
            assertEquals(200, ackRes.statusCode());
            Message ack = JsonCodec.decode(ackRes.body());
            assertEquals(MessageType.ACK, ack.type());
            assertEquals(1L, ack.serverSeq());
            assertEquals(1, metrics.inCount.get());

            // 4. Bob receives CHAT over SSE with id="1" and exact body preserved
            SseEvent live = bobStream.next();
            assertEquals("message", live.event());
            assertEquals("1", live.id());
            assertEquals(MessageType.CHAT, live.message().type());
            assertEquals("alice", live.message().from());
            assertEquals(trickyBody, live.message().body());
        }

        // Bob goes offline while Alice sends seq 2 and seq 3
        for (int i = 2; i <= 3; i++) {
            Message m = new Message(MessageType.CHAT, "alice-1-" + i, 0L, null, "bob", null,
                    "missed-" + i, System.currentTimeMillis(), null, null, aliceTok, 0L, null, null, null);
            assertEquals(200, postJson("/api/b/send", JsonCodec.encode(m)).statusCode());
        }

        // Bob reconnects with query lastSeq=0 BUT Last-Event-ID: 1 (header MUST override query param!)
        try (SseReader bobResume = new SseReader(
                baseUrl() + "/api/b/stream?token=" + bobTok + "&sid=bob-s2&lastSeq=0", "1")) {
            SseEvent resumeBatch = bobResume.next();
            assertEquals("message", resumeBatch.event());
            assertEquals("3", resumeBatch.id()); // max serverSeq in non-empty SYNC_BATCH
            assertEquals(MessageType.SYNC_BATCH, resumeBatch.message().type());
            assertEquals(List.of(2L, 3L),
                    resumeBatch.message().messages().stream().map(Message::serverSeq).toList());
        }
    }

    // ---------- local fakes (strictly inside com.csen503.protocol.b) ----------

    private static final class FakeAuthService implements AuthService {
        private final Map<String, String> passwords = new ConcurrentHashMap<>();
        private final Map<String, String> tokens = new ConcurrentHashMap<>();

        @Override
        public String register(String username, String password) throws ChatException {
            if (passwords.putIfAbsent(username, password) != null) {
                throw new ChatException("username already taken");
            }
            String tok = "tok-" + username;
            tokens.put(tok, username);
            return tok;
        }

        @Override
        public String login(String username, String password) throws ChatException {
            String stored = passwords.get(username);
            if (stored == null || !stored.equals(password)) {
                throw new ChatException("invalid credentials");
            }
            String tok = "tok-" + username;
            tokens.put(tok, username);
            return tok;
        }

        @Override
        public String userForToken(String token) {
            return tokens.get(token);
        }

        @Override
        public boolean userExists(String username) {
            return passwords.containsKey(username);
        }

        @Override
        public List<String> allUsers() {
            return passwords.keySet().stream().sorted().toList();
        }
    }

    private static final class FakeRegistry implements SessionRegistry {
        private final List<ClientSession> sessions = new CopyOnWriteArrayList<>();

        @Override
        public void register(ClientSession s) {
            if (!sessions.contains(s)) sessions.add(s);
        }

        @Override
        public void unregister(ClientSession s) {
            sessions.remove(s);
        }

        @Override
        public List<ClientSession> sessionsFor(String userId) {
            return sessions.stream().filter(s -> userId.equals(s.userId())).toList();
        }

        @Override
        public List<ClientSession> all() {
            return List.copyOf(sessions);
        }

        @Override
        public int activeCount() {
            return sessions.size();
        }
    }

    private static final class FakeMetrics implements Metrics {
        final AtomicInteger inCount = new AtomicInteger();

        @Override
        public void messageIn(int bytes) {
            inCount.incrementAndGet();
        }

        @Override
        public void messageOut(int bytes) {
        }

        @Override
        public void processingTime(long nanos) {
        }

        @Override
        public MetricsSnapshot snapshot() {
            return new MetricsSnapshot(0, inCount.get(), 0, 0, 0, 0, 0);
        }
    }

    private static final class FakeGroupService implements GroupService {
        private final Map<String, List<String>> groups = new ConcurrentHashMap<>();

        @Override
        public Message createGroup(String creator, String msgId, String groupId, List<String> members, long ts) {
            TreeSet<String> all = new TreeSet<>(members);
            all.add(creator);
            List<String> sorted = List.copyOf(all);
            groups.put(groupId, sorted);
            return Message.groupInfo(msgId, creator, groupId, sorted, ts);
        }

        @Override
        public boolean isMember(String groupId, String username) {
            return groups.getOrDefault(groupId, List.of()).contains(username);
        }

        @Override
        public List<String> members(String groupId) {
            return groups.getOrDefault(groupId, List.of());
        }
    }

    private static final class FakeRouter implements MessageRouter {
        private final SessionRegistry registry;
        private final GroupService groups;

        FakeRouter(SessionRegistry registry, GroupService groups) {
            this.registry = registry;
            this.groups = groups;
        }

        @Override
        public void route(Message stored) {
            TreeSet<String> targets = new TreeSet<>();
            if (stored.to() != null) {
                targets.add(stored.to());
                targets.add(stored.from());
            } else if (stored.groupId() != null) {
                targets.addAll(groups.members(stored.groupId()));
            }
            for (String u : targets) {
                for (ClientSession s : registry.sessionsFor(u)) {
                    s.send(stored);
                }
            }
        }
    }

    private static final class FakeMessageStore implements MessageStore {
        private final List<Message> saved = new ArrayList<>();
        private final Map<String, Message> byMsgId = new HashMap<>();

        @Override
        public synchronized Message findByMsgId(String msgId) {
            return byMsgId.get(msgId);
        }

        @Override
        public synchronized void save(Message m) {
            saved.add(m);
            byMsgId.put(m.msgId(), m);
        }

        @Override
        public synchronized long maxSeq() {
            return saved.stream().mapToLong(Message::serverSeq).max().orElse(0L);
        }

        @Override
        public synchronized List<Message> messagesForUser(String username, long afterSeq) {
            return saved.stream()
                    .filter(m -> m.serverSeq() > afterSeq)
                    .filter(m -> username.equals(m.from()) || username.equals(m.to()))
                    .sorted(Comparator.comparingLong(Message::serverSeq))
                    .toList();
        }

        @Override
        public void saveGroup(String groupId, String creator, List<String> members) {
        }

        @Override
        public List<String> groupMembers(String groupId) {
            return List.of();
        }

        @Override
        public List<String> groupsOf(String username) {
            return List.of();
        }

        @Override
        public boolean createUser(String username, String passwordHash) {
            return true;
        }

        @Override
        public String passwordHash(String username) {
            return null;
        }

        @Override
        public List<String> allUsers() {
            return List.of();
        }

        @Override
        public void saveToken(String token, String username) {
        }

        @Override
        public String userForToken(String token) {
            return null;
        }

        @Override
        public void close() {
        }
    }
}
