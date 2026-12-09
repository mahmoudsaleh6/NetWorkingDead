// OWNER: Mahmoud
package com.csen503.protocol.a;

import com.csen503.core.QueuedSession;
import com.csen503.core.SessionRegistry;
import com.csen503.metrics.Metrics;
import com.csen503.model.Message;
import io.javalin.websocket.WsContext;

/** One Protocol A connection. All queueing logic is in QueuedSession; this class only knows how to write a frame. */
public class WebSocketSession extends QueuedSession {
    private final WsContext ctx;

    public WebSocketSession(WsContext ctx, String userId, SessionRegistry registry, Metrics metrics) {
        super(ctx.sessionId(), userId, "A", registry, metrics);
        this.ctx = ctx;
        startSender();
    }

    @Override
    protected void transmit(Message m, String json) {
        ctx.send(json); // one call = one text frame = one message
    }

    @Override
    protected void closeTransport() {
        try {
            ctx.closeSession();
        } catch (Exception ignored) {
            // already closed
        }
    }
}
