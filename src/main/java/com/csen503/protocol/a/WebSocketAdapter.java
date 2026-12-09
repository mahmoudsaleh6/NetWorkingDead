// OWNER: Mahmoud
package com.csen503.protocol.a;

import com.csen503.auth.AuthService;
import com.csen503.codec.JsonCodec;
import com.csen503.codec.MessageValidator;
import com.csen503.core.ChatException;
import com.csen503.core.ProtocolAdapter;
import com.csen503.core.SessionRegistry;
import com.csen503.metrics.Metrics;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import com.csen503.reliability.InboundDispatcher;
import io.javalin.Javalin;
import io.javalin.websocket.WsContext;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Protocol A: JSON over WebSocket, endpoint /ws.
 *
 * FRAMING: TCP is a byte stream with no message borders. WebSocket adds them: each text frame carries its
 * own length, and we put exactly one JSON message in it. So fast messages are never merged or split.
 * ESCAPING: JSON turns quotes, backslashes and newlines inside the text into escape sequences and
 * decoding restores them, so special characters arrive exactly as typed.
 */
public class WebSocketAdapter implements ProtocolAdapter {
    private static final Logger LOG = LoggerFactory.getLogger(WebSocketAdapter.class);
    private final AuthService auth;
    private final InboundDispatcher dispatcher;
    private final SessionRegistry registry;
    private final Metrics metrics;
    /** WebSocket id -> session. Only logged-in connections are in here. */
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    public WebSocketAdapter(AuthService auth, InboundDispatcher dispatcher, SessionRegistry registry, Metrics metrics) {
        this.auth = auth;
        this.dispatcher = dispatcher;
        this.registry = registry;
        this.metrics = metrics;
    }

    @Override
    public String name() {
        return "A";
    }

    @Override
    public void register(Javalin app) {
        app.ws("/ws", ws -> {
            ws.onMessage(ctx -> onFrame(ctx, ctx.message()));
            ws.onClose(this::onGone);
            ws.onError(this::onGone);
        });
    }

    /** Catches everything: one bad frame or client must never affect the others. */
    private void onFrame(WsContext ctx, String text) {
        try {
            WebSocketSession session = sessions.get(ctx.sessionId());
            if (session == null) login(ctx, text);
            else handle(session, text);
        } catch (Exception e) {
            LOG.warn("frame failed sid={}: {}", ctx.sessionId(), e.toString());
        }
    }

    /** The first frame must be REGISTER or LOGIN; anything else gets an ERROR and the socket is closed. */
    private void login(WsContext ctx, String text) {
        try {
            Message m = JsonCodec.decode(text);
            MessageValidator.validateLogin(m);
            String token;
            String user;
            if (MessageType.REGISTER.equals(m.type())) {
                token = auth.register(m.username(), m.password());
                user = m.username();
            } else if (m.token() != null) { // silent reconnect: the phone kept its token
                token = m.token();
                user = auth.userForToken(token);
                if (user == null) throw new ChatException("invalid token");
            } else {
                token = auth.login(m.username(), m.password());
                user = m.username();
            }
            WebSocketSession session = new WebSocketSession(ctx, user, registry, metrics);
            sessions.put(ctx.sessionId(), session);
            session.send(Message.loginOk(user, token));
            dispatcher.onAuthenticated(session, m.lastSeq()); // registers it and pushes what it missed
        } catch (ChatException e) {
            ctx.send(JsonCodec.encode(Message.error(null, e.getMessage())));
            ctx.closeSession();
        }
    }

    private void handle(WebSocketSession session, String text) {
        session.touch(); // any frame proves the phone is alive
        try {
            Message m = JsonCodec.decode(text);
            if (MessageType.PONG.equals(m.type())) return;
            if (MessageType.CHAT.equals(m.type()) || MessageType.GROUP_CREATE.equals(m.type())) {
                metrics.messageIn(text.getBytes(StandardCharsets.UTF_8).length);
            }
            session.send(dispatcher.onMessage(session.userId(), m)); // ACK or ERROR
        } catch (ChatException e) {
            session.send(Message.error(null, e.getMessage())); // bad JSON: report it, keep the connection
        }
    }

    private void onGone(WsContext ctx) {
        WebSocketSession session = sessions.remove(ctx.sessionId());
        if (session != null) session.close();
    }
}
