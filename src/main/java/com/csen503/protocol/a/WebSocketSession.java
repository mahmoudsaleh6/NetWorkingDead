// OWNER: Mahmoud
package com.csen503.protocol.a;

import com.csen503.core.QueuedSession;
import com.csen503.core.SessionRegistry;
import com.csen503.metrics.Metrics;
import com.csen503.model.Message;
import io.javalin.websocket.WsContext;

/** One Protocol A connection. */
public class WebSocketSession extends QueuedSession {
    private final WsContext ctx;

    public WebSocketSession(WsContext ctx, String userId, SessionRegistry registry, Metrics metrics) {
        super(ctx.sessionId(), userId, "A", registry, metrics);
        this.ctx = ctx;
        // Mahmoud: startSender() must become the LAST line of this constructor.
    }

    @Override
    protected void transmit(Message m, String json) throws Exception {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    protected void closeTransport() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }
}
