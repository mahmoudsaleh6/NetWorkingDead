// OWNER: M2
package com.csen503.protocol.b;

import com.csen503.core.QueuedSession;
import com.csen503.core.SessionRegistry;
import com.csen503.metrics.Metrics;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import io.javalin.http.sse.SseClient;
import java.io.IOException;

/**
 * One Protocol B connection backed by an open Server-Sent Events (SSE) stream.
 * Inherits the non-blocking per-session outbound queue and virtual sender thread from QueuedSession.
 */
public class SseSession extends QueuedSession {
    private final SseClient client;

    public SseSession(String sid, SseClient client, String userId, SessionRegistry registry, Metrics metrics) {
        super(sid, userId, "B", registry, metrics);
        this.client = client;
        // Must be the LAST line of the constructor so this.client is initialized before the sender thread runs.
        startSender();
    }

    /**
     * Selects the SSE event id for a server-to-client frame (contract 8.2):
     * - CHAT and GROUP_INFO: their serverSeq (so browsers track Last-Event-ID automatically).
     * - Non-empty SYNC_BATCH: the maximum serverSeq in the batch.
     * - Empty SYNC_BATCH, PING, ERROR, and all other frames: null (no id line emitted).
     */
    static String eventIdFor(Message m) {
        if (m == null) {
            return null;
        }
        if (MessageType.CHAT.equals(m.type()) || MessageType.GROUP_INFO.equals(m.type())) {
            return m.serverSeq() > 0 ? Long.toString(m.serverSeq()) : null;
        }
        if (MessageType.SYNC_BATCH.equals(m.type()) && m.messages() != null && !m.messages().isEmpty()) {
            long maxSeq = m.messages().stream().mapToLong(Message::serverSeq).max().orElse(0L);
            return maxSeq > 0 ? Long.toString(maxSeq) : null;
        }
        return null;
    }

    @Override
    protected void transmit(Message m, String json) throws Exception {
        if (client.terminated()) {
            throw new IOException("SSE stream already terminated for sid=" + id());
        }
        // JsonCodec always produces compact single-line JSON (escaping real newlines inside strings),
        // so an SSE "data:" line never splits a message even when the body contains newlines or Unicode.
        String eventId = eventIdFor(m);
        if (eventId != null) {
            client.sendEvent("message", json, eventId);
        } else {
            client.sendEvent("message", json);
        }
        // Javalin's SseClient marks itself terminated if the underlying write fails; throw so QueuedSession closes.
        if (client.terminated()) {
            throw new IOException("SSE stream terminated during send for sid=" + id());
        }
    }

    @Override
    protected void closeTransport() {
        try {
            client.close();
        } catch (Exception ignored) {
            // Contract: closeTransport() must never throw.
        }
    }
}
