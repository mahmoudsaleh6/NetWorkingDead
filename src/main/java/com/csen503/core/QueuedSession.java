// OWNER: Mahmoud
package com.csen503.core;

import com.csen503.metrics.Metrics;
import com.csen503.model.Message;

/** Base of every connection: an outbound queue drained by the session's own thread. */
public abstract class QueuedSession implements ClientSession {
    private final String id;
    private final String userId;
    private final String protocol;
    private final SessionRegistry registry;
    private final Metrics metrics;

    protected QueuedSession(String id, String userId, String protocol, SessionRegistry registry, Metrics metrics) {
        this.id = id;
        this.userId = userId;
        this.protocol = protocol;
        this.registry = registry;
        this.metrics = metrics;
    }

    @Override
    public String id() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public String userId() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public String protocol() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public final void send(Message m) {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public final void close() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public final void touch() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public final long lastSeenMs() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    /** Starts this session's own sender (virtual) thread. Subclasses MUST call it as the LAST line of their constructor. */
    protected final void startSender() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    /** Called ONLY from this session's own sender thread, one frame at a time, in enqueue order. Throw on failure. */
    protected abstract void transmit(Message m, String json) throws Exception;

    /** Close the underlying socket/stream. Must not throw. */
    protected abstract void closeTransport();
}
