// OWNER: M2
package com.csen503.protocol.b;

import com.csen503.core.QueuedSession;
import com.csen503.core.SessionRegistry;
import com.csen503.metrics.Metrics;
import com.csen503.model.Message;
import io.javalin.http.sse.SseClient;

/** One Protocol B connection (an open SSE stream). */
public class SseSession extends QueuedSession {
    private final SseClient client;

    public SseSession(String sid, SseClient client, String userId, SessionRegistry registry, Metrics metrics) {
        super(sid, userId, "B", registry, metrics);
        this.client = client;
        // M2: startSender() must become the LAST line of this constructor.
    }

    @Override
    protected void transmit(Message m, String json) throws Exception {
        throw new UnsupportedOperationException("TODO M2");
    }

    @Override
    protected void closeTransport() {
        throw new UnsupportedOperationException("TODO M2");
    }
}
