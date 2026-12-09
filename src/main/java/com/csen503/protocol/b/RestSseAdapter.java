// OWNER: M2
package com.csen503.protocol.b;

import com.csen503.auth.AuthService;
import com.csen503.codec.JsonCodec;
import com.csen503.codec.MessageValidator;
import com.csen503.core.ChatException;
import com.csen503.core.ClientSession;
import com.csen503.core.ProtocolAdapter;
import com.csen503.core.SessionRegistry;
import com.csen503.metrics.Metrics;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import com.csen503.reliability.InboundDispatcher;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.sse.SseClient;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Protocol B: HTTP REST for sending/auth/ping and Server-Sent Events (SSE) for receiving, under /api/b.
 * Shares InboundDispatcher, SessionRegistry, AuthService, and Metrics with Protocol A so users on
 * both protocols chat transparently in the same rooms.
 */
public class RestSseAdapter implements ProtocolAdapter {
    private static final Logger LOG = LoggerFactory.getLogger(RestSseAdapter.class);
    private static final String JSON_UTF8 = "application/json; charset=utf-8";

    private final AuthService auth;
    private final InboundDispatcher dispatcher;
    private final SessionRegistry registry;
    private final Metrics metrics;

    public RestSseAdapter(AuthService auth, InboundDispatcher dispatcher, SessionRegistry registry, Metrics metrics) {
        this.auth = auth;
        this.dispatcher = dispatcher;
        this.registry = registry;
        this.metrics = metrics;
    }

    @Override
    public String name() {
        return "B";
    }

    @Override
    public void register(Javalin app) {
        app.post("/api/b/register", this::handleRegister);
        app.post("/api/b/login", this::handleLogin);
        app.sse("/api/b/stream", this::handleStream);
        app.post("/api/b/send", this::handleSend);
        app.post("/api/b/ping", this::handlePing);
    }

    /** POST /api/b/register — creates an account and returns 200 LOGIN_OK or 400 ERROR. */
    private void handleRegister(Context ctx) {
        try {
            Message m = JsonCodec.decode(utf8Body(ctx));
            if (!MessageType.REGISTER.equals(m.type())) {
                throw new ChatException("expected REGISTER");
            }
            MessageValidator.validateLogin(m);
            String token = auth.register(m.username(), m.password());
            sendJson(ctx, 200, Message.loginOk(m.username(), token));
        } catch (ChatException e) {
            sendJson(ctx, 400, Message.error(null, e.getMessage()));
        } catch (Exception e) {
            LOG.error("unexpected error in /api/b/register", e);
            sendJson(ctx, 500, Message.error(null, "server error"));
        }
    }

    /** POST /api/b/login — logs in with username+password or reconnect token; returns 200 LOGIN_OK or 401 ERROR. */
    private void handleLogin(Context ctx) {
        try {
            Message m = JsonCodec.decode(utf8Body(ctx));
            if (!MessageType.LOGIN.equals(m.type())) {
                throw new ChatException("expected LOGIN");
            }
            MessageValidator.validateLogin(m);
            if (m.token() != null) {
                String user = auth.userForToken(m.token());
                if (user == null) {
                    sendJson(ctx, 401, Message.error(null, "invalid token"));
                    return;
                }
                sendJson(ctx, 200, Message.loginOk(user, m.token()));
            } else {
                String token = auth.login(m.username(), m.password());
                sendJson(ctx, 200, Message.loginOk(m.username(), token));
            }
        } catch (ChatException e) {
            sendJson(ctx, 401, Message.error(null, e.getMessage()));
        } catch (Exception e) {
            LOG.error("unexpected error in /api/b/login", e);
            sendJson(ctx, 500, Message.error(null, "server error"));
        }
    }

    /**
     * GET /api/b/stream?token=T&sid=S&lastSeq=N — opens the one-way server->client SSE stream.
     * Browsers' EventSource reconnects automatically and sends the Last-Event-ID header,
     * which overrides lastSeq and gives Protocol B gap-free resume for free.
     */
    private void handleStream(SseClient client) {
        try {
            String token = client.ctx().queryParam("token");
            String user = (token != null && !token.isBlank()) ? auth.userForToken(token) : null;
            if (user == null) {
                client.sendEvent("message", JsonCodec.encode(Message.error(null, "invalid token")));
                client.close();
                return;
            }

            String sid = client.ctx().queryParam("sid");
            if (sid == null || sid.isBlank()) {
                sid = UUID.randomUUID().toString();
            }

            long lastSeq = parseNonNegativeLong(client.ctx().queryParam("lastSeq"), 0L);
            // Browsers' EventSource sends Last-Event-ID on automatic reconnect; if valid, it overrides lastSeq.
            String lastEventId = client.ctx().header("Last-Event-ID");
            if (lastEventId != null && !lastEventId.isBlank()) {
                Long parsedHeader = tryParseNonNegativeLong(lastEventId);
                if (parsedHeader != null) {
                    lastSeq = parsedHeader;
                }
            }

            // If the client reconnected with the same sid (e.g. ChatClient or browser EventSource
            // after airplane mode) before Jetty noticed the old dead stream, close the stale session
            // first so it cannot steal /ping touches or later unregister the fresh session.
            for (ClientSession existing : registry.sessionsFor(user)) {
                if ("B".equals(existing.protocol()) && sid.equals(existing.id())) {
                    existing.close();
                }
            }

            client.keepAlive();
            SseSession session = new SseSession(sid, client, user, registry, metrics);
            client.onClose(session::close);
            dispatcher.onAuthenticated(session, lastSeq);
        } catch (Exception e) {
            LOG.error("unexpected error in /api/b/stream", e);
            try {
                client.sendEvent("message", JsonCodec.encode(Message.error(null, "server error")));
            } catch (Exception ignored) {
                // stream already closed
            }
            try {
                client.close();
            } catch (Exception ignored) {
                // never throw to Javalin
            }
        }
    }

    /**
     * POST /api/b/send — accepts a CHAT or GROUP_CREATE frame with token (and optional sid).
     * Returns 200 ACK (after durable storage), 400 ERROR, or 401 ERROR on invalid token.
     */
    private void handleSend(Context ctx) {
        try {
            byte[] rawBytes = ctx.bodyAsBytes();
            String raw = new String(rawBytes, StandardCharsets.UTF_8);
            JsonObject obj = parseJsonObject(raw);
            String token = stringField(obj, "token");
            String sid = stringField(obj, "sid");

            String user = (token != null && !token.isBlank()) ? auth.userForToken(token) : null;
            if (user == null) {
                sendJson(ctx, 401, Message.error(stringField(obj, "msgId"), "invalid token"));
                return;
            }

            Message m = JsonCodec.decode(raw);
            metrics.messageIn(rawBytes.length);
            touchSession(user, sid);

            Message reply = dispatcher.onMessage(user, m);
            int status = MessageType.ACK.equals(reply.type()) ? 200 : 400;
            sendJson(ctx, status, reply);
        } catch (ChatException e) {
            sendJson(ctx, 400, Message.error(null, e.getMessage()));
        } catch (Exception e) {
            LOG.error("unexpected error in /api/b/send", e);
            sendJson(ctx, 500, Message.error(null, "server error"));
        }
    }

    /**
     * POST /api/b/ping — keeps the client's SSE session alive (touch() every 3 s).
     * Returns 200 PONG, 401 ERROR on invalid token, or 404 ERROR if no open stream has that sid
     * (telling the client to reopen /api/b/stream).
     */
    private void handlePing(Context ctx) {
        try {
            JsonObject obj = parseJsonObject(utf8Body(ctx));
            String token = stringField(obj, "token");
            String sid = stringField(obj, "sid");

            String user = (token != null && !token.isBlank()) ? auth.userForToken(token) : null;
            if (user == null) {
                sendJson(ctx, 401, Message.error(null, "invalid token"));
                return;
            }

            if (touchSession(user, sid)) {
                sendJson(ctx, 200, Message.pong());
            } else {
                sendJson(ctx, 404, Message.error(null, "session not found"));
            }
        } catch (ChatException e) {
            sendJson(ctx, 400, Message.error(null, e.getMessage()));
        } catch (Exception e) {
            LOG.error("unexpected error in /api/b/ping", e);
            sendJson(ctx, 500, Message.error(null, "server error"));
        }
    }

    // ---------- helpers ----------

    private boolean touchSession(String userId, String sid) {
        if (sid == null || sid.isBlank()) {
            return false;
        }
        boolean touched = false;
        for (ClientSession s : registry.sessionsFor(userId)) {
            if (sid.equals(s.id())) {
                s.touch();
                touched = true;
            }
        }
        return touched;
    }

    private static String utf8Body(Context ctx) {
        return new String(ctx.bodyAsBytes(), StandardCharsets.UTF_8);
    }

    private static void sendJson(Context ctx, int status, Message reply) {
        ctx.status(status)
                .contentType(JSON_UTF8)
                .result(JsonCodec.encode(reply));
    }

    private static JsonObject parseJsonObject(String raw) throws ChatException {
        try {
            JsonElement el = JsonParser.parseString(raw);
            if (el == null || !el.isJsonObject()) {
                throw new ChatException("bad JSON: expected object");
            }
            return el.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new ChatException("bad JSON: " + e.getMessage());
        }
    }

    private static String stringField(JsonObject obj, String name) {
        JsonElement el = obj.get(name);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return null;
        }
        return el.getAsString();
    }

    private static long parseNonNegativeLong(String value, long fallback) {
        Long parsed = tryParseNonNegativeLong(value);
        return parsed != null ? parsed : fallback;
    }

    private static Long tryParseNonNegativeLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            long n = Long.parseLong(value.trim());
            return n >= 0L ? n : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
