// OWNER: M3
package com.csen503.tools;

import com.csen503.codec.JsonCodec;
import com.csen503.core.ChatException;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Java chat client used by the integration tests and benchmarks (contract 10). It speaks both protocols.
 * Reliability on this side: every message stays in the OUTBOX and is resent with the SAME msgId until the server
 * ACKs it (no loss); received messages are kept by msgId, so a repeat is ignored (no duplicates).
 */
public class ChatClient implements AutoCloseable {
    private final String baseUrl;
    private final String protocol;
    private final HttpClient http = newHttp();
    private final String sid = UUID.randomUUID().toString();
    private final long startMillis = System.currentTimeMillis();
    private final AtomicLong counter = new AtomicLong();
    private final AtomicLong lastSeq = new AtomicLong();
    /** Not yet ACKed, oldest first, so a flush after reconnecting keeps the original order. */
    private final Map<String, Message> outbox = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<String, Message> received = new ConcurrentHashMap<>();
    private final List<Consumer<Message>> listeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Message>> rawListeners = new CopyOnWriteArrayList<>();
    /** One sender thread: messages leave one at a time, in the order the user sent them. */
    private final ExecutorService sender = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
    /** Goes up on every connect/disconnect; events from an older connection are ignored. */
    private final AtomicInteger generation = new AtomicInteger();

    private volatile String username;
    private volatile String token;
    private volatile boolean linkUp;
    private volatile boolean paused;
    private volatile boolean closed;
    private volatile WebSocket ws;          // Protocol A
    private volatile HttpClient streamHttp; // Protocol B: owns the open SSE stream
    private volatile CompletableFuture<Void> synced = new CompletableFuture<>();

    public ChatClient(String baseUrl, String protocol) {
        this.baseUrl = baseUrl;
        this.protocol = protocol;
        timer.scheduleWithFixedDelay(this::resendOutbox, 2, 2, TimeUnit.SECONDS);
        timer.scheduleWithFixedDelay(this::reconnectIfDown, 1, 1, TimeUnit.SECONDS);
        if ("B".equals(protocol)) timer.scheduleWithFixedDelay(this::pingB, 3, 3, TimeUnit.SECONDS);
    }

    // ---------- public API ----------

    public void register(String username, String password) throws Exception {
        connect(credentials(MessageType.REGISTER, username, password, null));
    }

    public void login(String username, String password) throws Exception {
        connect(credentials(MessageType.LOGIN, username, password, null));
    }

    public String sendTo(String to, String body) {
        return submit(MessageType.CHAT, to, null, body, null);
    }

    public String sendToGroup(String groupId, String body) {
        return submit(MessageType.CHAT, null, groupId, body, null);
    }

    public String createGroup(String groupId, List<String> members) {
        return submit(MessageType.GROUP_CREATE, null, groupId, null, members);
    }

    /** Sends exactly this frame once (tests only): no outbox, no retry. */
    public void sendRaw(Message m) {
        transmit(m);
    }

    public void onMessage(Consumer<Message> l) {
        listeners.add(l);
    }

    public void onRaw(Consumer<Message> l) {
        rawListeners.add(l);
    }

    public List<Message> received() {
        return received.values().stream().sorted(Comparator.comparingLong(Message::serverSeq)).toList();
    }

    public int pendingCount() {
        return outbox.size();
    }

    public long lastSeq() {
        return lastSeq.get();
    }

    /** Simulates airplane mode: drop the link with no goodbye and stay offline. */
    public void disconnectAbruptly() {
        paused = true;
        dropLink();
    }

    public void reconnect() {
        paused = false;
        reconnectIfDown();
    }

    @Override
    public void close() {
        closed = true;
        WebSocket w = ws;
        if (w != null && linkUp) {
            try {
                w.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(1, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // closing anyway
            }
        }
        dropLink();
        timer.shutdownNow();
        sender.shutdownNow();
        http.shutdownNow();
    }

    // ---------- sending ----------

    private String submit(String type, String to, String groupId, String body, List<String> members) {
        String msgId = username + "-" + startMillis + "-" + counter.incrementAndGet();
        Message m = new Message(type, msgId, 0L, null, to, groupId, body, System.currentTimeMillis(),
                null, null, null, 0L, members, null, null);
        outbox.put(msgId, m);
        transmit(m);
        return msgId;
    }

    private void transmit(Message m) {
        try {
            sender.execute(() -> {
                if (!linkUp) return; // it stays in the outbox and is flushed after reconnecting
                int gen = generation.get();
                try {
                    if ("A".equals(protocol)) ws.sendText(JsonCodec.encode(m), true).get(5, TimeUnit.SECONDS);
                    else handleIncoming(JsonCodec.decode(post("/api/b/send", m).body())); // the response is the ACK
                } catch (Exception e) {
                    linkLost(gen);
                }
            });
        } catch (RejectedExecutionException ignored) {
            // client closed
        }
    }

    private void resendOutbox() {
        if (!linkUp) return;
        List<Message> pending;
        synchronized (outbox) {
            pending = new ArrayList<>(outbox.values());
        }
        long now = System.currentTimeMillis();
        pending.stream().filter(m -> now - m.timestampMs() > 1500).forEach(this::transmit);
    }

    // ---------- receiving ----------

    /** Every frame of both protocols ends up here. synchronized: A and B deliver from different threads. */
    synchronized void handleIncoming(Message m) {
        rawListeners.forEach(l -> l.accept(m));
        switch (m.type()) {
            case MessageType.LOGIN_OK -> {
                username = m.username();
                token = m.token();
            }
            case MessageType.ACK -> outbox.remove(m.msgId());
            case MessageType.ERROR -> {
                if (m.msgId() != null) {
                    outbox.remove(m.msgId());
                    System.err.println("rejected " + m.msgId() + ": " + m.error());
                } else {
                    synced.completeExceptionally(new ChatException(m.error())); // login failed
                }
            }
            case MessageType.CHAT, MessageType.GROUP_INFO -> keep(m);
            case MessageType.SYNC_BATCH -> {
                if (m.messages() != null) m.messages().forEach(this::keep);
                synced.complete(null);
            }
            case MessageType.PING -> {
                if ("A".equals(protocol)) transmit(Message.pong());
            }
            default -> { }
        }
    }

    private void keep(Message m) {
        // lastSeq only moves with RECEIVED messages, never with ACKs: an ACK for 9 does not mean we have 8.
        lastSeq.accumulateAndGet(m.serverSeq(), Math::max);
        if (received.put(m.msgId(), m) == null) listeners.forEach(l -> l.accept(m));
    }

    // ---------- connecting ----------

    private static Message credentials(String type, String user, String password, String token) {
        return new Message(type, null, 0L, null, null, null, null, 0L, user, password, token, 0L, null, null, null);
    }

    private synchronized void startAttempt() {
        synced = new CompletableFuture<>();
    }

    private void connect(Message login) throws Exception {
        synchronized (generation) { // one connection attempt at a time
            dropLink();
            startAttempt();
            int gen = generation.get();
            try {
                if ("A".equals(protocol)) openA(login, gen);
                else openB(login, gen);
                synced.get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                dropLink();
                throw e.getCause() instanceof Exception cause ? cause : e;
            }
            if (gen != generation.get()) throw new IOException("link dropped while connecting");
            linkUp = true;
            synchronized (outbox) {
                outbox.values().forEach(this::transmit); // flush what was written while offline
            }
        }
    }

    private void openA(Message login, int gen) throws Exception {
        Message first = new Message(login.type(), null, 0L, null, null, null, null, 0L, login.username(),
                login.password(), login.token(), lastSeq.get(), null, null, null);
        ws = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
                .buildAsync(URI.create(baseUrl.replaceFirst("http", "ws") + "/ws"), new WsListener(gen))
                .get(5, TimeUnit.SECONDS);
        ws.sendText(JsonCodec.encode(first), true).get(5, TimeUnit.SECONDS);
    }

    private void openB(Message login, int gen) throws Exception {
        if (login.password() != null) {
            String path = MessageType.REGISTER.equals(login.type()) ? "/api/b/register" : "/api/b/login";
            Message reply = JsonCodec.decode(post(path, login).body());
            if (MessageType.ERROR.equals(reply.type())) throw new ChatException(reply.error());
            handleIncoming(reply);
        }
        HttpClient own = newHttp();
        streamHttp = own;
        Thread.ofPlatform().daemon().start(() -> readStream(own, gen));
    }

    /** SSE format: "id:", "event:" and "data:" lines; a blank line ends the event. Our data is always one line. */
    private void readStream(HttpClient own, int gen) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/b/stream?token=" + token + "&sid=" + sid
                    + "&lastSeq=" + lastSeq)).header("Accept", "text/event-stream")
                    .header("Last-Event-ID", String.valueOf(lastSeq)).build();
            String data = null;
            for (String line : (Iterable<String>) own.send(req, HttpResponse.BodyHandlers.ofLines()).body()::iterator) {
                if (gen != generation.get()) return;
                if (line.startsWith("data:")) {
                    data = line.substring(5).strip();
                } else if (line.isEmpty() && data != null) {
                    handleIncoming(JsonCodec.decode(data));
                    data = null;
                }
            }
        } catch (Exception e) {
            // the stream broke: linkLost below starts the reconnect
        }
        linkLost(gen);
    }

    /** Runs every second: reconnects by itself with the token and the last serverSeq we have. */
    private void reconnectIfDown() {
        if (linkUp || paused || closed || token == null) return;
        try {
            connect(credentials(MessageType.LOGIN, null, null, token));
        } catch (Exception e) {
            // still offline: the timer tries again
        }
    }

    private void linkLost(int gen) {
        if (gen == generation.get()) dropLink();
    }

    private void dropLink() {
        generation.incrementAndGet();
        linkUp = false;
        WebSocket w = ws;
        if (w != null) w.abort();
        HttpClient s = streamHttp;
        if (s != null) s.shutdownNow();
    }

    // ---------- HTTP helpers (Protocol B) ----------

    private static HttpClient newHttp() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** token and sid are added on top of the message JSON, because HTTP requests are independent of each other. */
    private HttpResponse<String> post(String path, Message m) throws Exception {
        JsonObject json = JsonParser.parseString(JsonCodec.encode(m)).getAsJsonObject();
        if (token != null && m.password() == null) json.addProperty("token", token);
        json.addProperty("sid", sid);
        return http.send(HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(json.toString())).build(), HttpResponse.BodyHandlers.ofString());
    }

    private void pingB() {
        if (!linkUp) return;
        int gen = generation.get();
        try {
            if (post("/api/b/ping", Message.pong()).statusCode() == 404) linkLost(gen); // stream gone: reopen it
        } catch (Exception e) {
            linkLost(gen);
        }
    }

    /** The JDK may hand over one frame in several pieces, so we collect them until last == true. */
    private final class WsListener implements WebSocket.Listener {
        private final int gen;
        private final StringBuilder buffer = new StringBuilder();

        WsListener(int gen) {
            this.gen = gen;
        }

        @Override
        public CompletionStage<?> onText(WebSocket w, CharSequence part, boolean last) {
            buffer.append(part);
            if (last) {
                String json = buffer.toString();
                buffer.setLength(0);
                try {
                    if (gen == generation.get()) handleIncoming(JsonCodec.decode(json));
                } catch (Exception e) {
                    System.err.println("bad frame: " + e);
                }
            }
            w.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket w, int code, String reason) {
            linkLost(gen);
            return null;
        }

        @Override
        public void onError(WebSocket w, Throwable error) {
            linkLost(gen);
        }
    }
}
