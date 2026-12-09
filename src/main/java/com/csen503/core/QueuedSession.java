// OWNER: Mahmoud
package com.csen503.core;

import com.csen503.codec.JsonCodec;
import com.csen503.metrics.Metrics;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base of every connection (both protocols): an outbound queue drained by the session's own thread.
 * WHY: writing to a slow or dead phone can block. Here only that phone's own sender thread waits;
 * whoever called send() has already moved on, so one client never delays another.
 */
public abstract class QueuedSession implements ClientSession {
    private static final Logger LOG = LoggerFactory.getLogger(QueuedSession.class);

    private final String id;
    private final String userId;
    private final String protocol;
    private final SessionRegistry registry;
    private final Metrics metrics;
    private final BlockingQueue<Message> queue = new LinkedBlockingQueue<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile long lastSeen = System.currentTimeMillis();
    private volatile Thread sender;

    protected QueuedSession(String id, String userId, String protocol, SessionRegistry registry, Metrics metrics) {
        this.id = id;
        this.userId = userId;
        this.protocol = protocol;
        this.registry = registry;
        this.metrics = metrics;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String userId() {
        return userId;
    }

    @Override
    public String protocol() {
        return protocol;
    }

    /** Only enqueues: no network I/O ever happens on the caller's thread. */
    @Override
    public final void send(Message m) {
        if (!closed.get()) queue.add(m);
    }

    /** Only the first call does the work, because the heartbeat, the sender and the socket callback may all call it. */
    @Override
    public final void close() {
        if (!closed.compareAndSet(false, true)) return;
        registry.unregister(this);
        // Closing a dead socket can block too, so it must not run on the caller (e.g. the heartbeat thread).
        Thread.ofVirtual().name("close-" + id).start(() -> {
            try {
                closeTransport();
            } catch (Exception e) {
                LOG.debug("closing transport of {} failed: {}", id, e.toString());
            }
            Thread t = sender;
            if (t != null) t.interrupt();
        });
    }

    @Override
    public final void touch() {
        lastSeen = System.currentTimeMillis();
    }

    @Override
    public final long lastSeenMs() {
        return lastSeen;
    }

    /** Starts this session's own sender (virtual) thread. Subclasses MUST call it as the LAST line of their constructor. */
    protected final void startSender() {
        sender = Thread.ofVirtual().name("send-" + id).start(this::sendLoop);
    }

    /** One thread + one FIFO queue = frames leave in exactly the order they were enqueued. */
    private void sendLoop() {
        try {
            while (!closed.get()) {
                Message m = queue.take();
                String json = JsonCodec.encode(m);
                transmit(m, json);
                if (!MessageType.PING.equals(m.type())) metrics.messageOut(json.getBytes(StandardCharsets.UTF_8).length);
            }
        } catch (InterruptedException e) {
            // Normal: close() woke us up.
        } catch (Exception e) {
            if (!closed.get()) LOG.info("send failed user={} sid={}: {}", userId, id, e.toString());
        } finally {
            close(); // a broken socket closes this session only
        }
    }

    /** Called ONLY from this session's own sender thread, one frame at a time, in enqueue order. Throw on failure. */
    protected abstract void transmit(Message m, String json) throws Exception;

    /** Close the underlying socket/stream. Must not throw. */
    protected abstract void closeTransport();
}
