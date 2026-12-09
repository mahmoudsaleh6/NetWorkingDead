// OWNER: M2
package com.csen503.reliability;

import com.csen503.auth.AuthService;
import com.csen503.codec.JsonCodec;
import com.csen503.codec.MessageValidator;
import com.csen503.core.ChatException;
import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import com.csen503.groups.GroupService;
import com.csen503.metrics.Metrics;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import com.csen503.routing.MessageRouter;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Single entry point for authenticated traffic of both Protocol A and Protocol B (contract 9).
 *
 * Ordering guarantee:
 * - One global orderLock guards both (register + syncOnConnect) and (accept + route).
 * - Because route() and syncOnConnect() only enqueue into non-blocking per-session queues,
 *   holding orderLock is cheap and ensures:
 *   (1) no live message slips in before a newly connected session's SYNC_BATCH out of order, and
 *   (2) every client observes messages in strictly increasing serverSeq order.
 */
public class InboundDispatcher {
    private static final Logger LOG = LoggerFactory.getLogger(InboundDispatcher.class);

    private final ReliabilityEngine engine;
    private final MessageRouter router;
    private final GroupService groups;
    private final AuthService auth;
    private final SessionRegistry registry;
    private final Metrics metrics;
    /** Serializes registration+sync with accept+route so serverSeq order is preserved end-to-end. */
    private final Object orderLock = new Object();

    public InboundDispatcher(ReliabilityEngine engine, MessageRouter router, GroupService groups, AuthService auth, SessionRegistry registry, Metrics metrics) {
        this.engine = engine;
        this.router = router;
        this.groups = groups;
        this.auth = auth;
        this.registry = registry;
        this.metrics = metrics;
    }

    /**
     * Called right after a session authenticates on either Protocol A or Protocol B.
     * Registers the session and immediately enqueues its SYNC_BATCH under orderLock so no live
     * message can be routed to this session ahead of its catch-up batch.
     */
    public void onAuthenticated(ClientSession s, long lastSeq) {
        synchronized (orderLock) {
            registry.register(s);
            engine.syncOnConnect(s, lastSeq);
        }
    }

    /**
     * Handles one authenticated inbound message (CHAT or GROUP_CREATE) from either protocol.
     * Always returns an ACK or ERROR frame for the sender; never returns null and never throws.
     */
    public Message onMessage(String userId, Message m) {
        long t0 = System.nanoTime();
        String msgId = (m != null) ? m.msgId() : null;
        try {
            if (m == null) {
                throw new ChatException("missing message");
            }
            // 1. Structural validation (never mutates body).
            MessageValidator.validateInbound(m);

            // 2. Strip any secrets (password/token/username/lastSeq) and enforce server-side sender identity.
            Message x = m.withoutSecrets().withFrom(userId);

            // 3. Enforce per-user msgId namespace so one user cannot collide with another user's idempotency keys.
            if (!x.msgId().startsWith(userId + "-")) {
                throw new ChatException("msgId must start with " + userId + "-");
            }

            // 4. Authorize target and transform GROUP_CREATE into a storable GROUP_INFO.
            if (MessageType.CHAT.equals(x.type())) {
                if (x.to() != null) {
                    if (!auth.userExists(x.to())) {
                        throw new ChatException("unknown user: " + x.to());
                    }
                } else {
                    if (!groups.isMember(x.groupId(), userId)) {
                        throw new ChatException("not a member of group: " + x.groupId());
                    }
                }
            } else if (MessageType.GROUP_CREATE.equals(x.type())) {
                x = groups.createGroup(userId, x.msgId(), x.groupId(), x.members(), x.timestampMs());
            } else {
                return Message.error(msgId, "unsupported type");
            }

            // 5. Persist (dedup + assign serverSeq) and enqueue to recipients atomically under orderLock.
            //    Persist happens BEFORE returning ACK; duplicates are re-ACKed without re-routing.
            Accepted acc;
            synchronized (orderLock) {
                acc = engine.accept(x);
                if (!acc.duplicate()) {
                    router.route(acc.stored());
                }
            }

            // 6. Log metadata only (never body, passwords, or tokens) and record server processing time.
            Message stored = acc.stored();
            if (!acc.duplicate()) {
                int bytes = JsonCodec.encode(stored).getBytes(StandardCharsets.UTF_8).length;
                LOG.info("seq={} from={} to={} group={} bytes={}",
                        stored.serverSeq(),
                        stored.from(),
                        stored.to() != null ? stored.to() : "-",
                        stored.groupId() != null ? stored.groupId() : "-",
                        bytes);
            }
            metrics.processingTime(System.nanoTime() - t0);
            return Message.ack(msgId, stored.serverSeq());
        } catch (ChatException e) {
            return Message.error(msgId, e.getMessage());
        } catch (Exception e) {
            LOG.error("unexpected error handling msgId={} from={}", msgId, userId, e);
            return Message.error(msgId, "server error");
        }
    }
}
