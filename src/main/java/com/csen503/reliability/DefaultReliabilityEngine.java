// OWNER: M2
package com.csen503.reliability;

import com.csen503.core.ClientSession;
import com.csen503.model.Message;
import com.csen503.storage.MessageStore;
import java.util.List;

/**
 * De-duplicates, numbers, and durably stores messages; resyncs reconnecting clients.
 *
 * Reliability design:
 * - msgId is the client-generated idempotency key: if a client retries after a lost ACK,
 *   finding the same msgId lets us return the original serverSeq without storing or routing a duplicate.
 * - serverSeq is a global, strictly increasing sequence number: clients track the highest
 *   serverSeq they have received and ask for everything after N with no gaps.
 * - Persist-before-ACK: we call store.save(stored) before returning Accepted (and therefore
 *   before the dispatcher sends ACK), so any ACKed message is already durable on disk.
 */
public class DefaultReliabilityEngine implements ReliabilityEngine {
    private final MessageStore store;
    /** Initialised from store.maxSeq() so sequence numbering continues cleanly after a server restart. */
    private long lastSeq;

    public DefaultReliabilityEngine(MessageStore store) {
        this.store = store;
        this.lastSeq = store.maxSeq();
    }

    @Override
    public synchronized Accepted accept(Message m) {
        // 1. Check idempotency key: a known msgId means the client retried (e.g. its ACK was lost).
        //    Return the already-stored record with duplicate=true so the caller re-ACKs the same
        //    serverSeq without storing a second copy or routing it again.
        Message existing = store.findByMsgId(m.msgId());
        if (existing != null) {
            return new Accepted(existing, true);
        }

        // 2. Assign the next global increasing serverSeq and persist BEFORE returning to be ACKed.
        //    store.save() is durable when it returns, guaranteeing an ACKed message is never lost.
        //    Only advance lastSeq after save succeeds so a storage failure cannot leave a sequence gap.
        long nextSeq = lastSeq + 1;
        Message stored = m.withSeq(nextSeq);
        store.save(stored);
        lastSeq = nextSeq;
        return new Accepted(stored, false);
    }

    /**
     * Automatic resync on connect/reconnect:
     * - Every client remembers the highest serverSeq it has received (lastSeq) and sends it at login.
     * - A new device sends 0 and receives its full chat history (enabling persistence across logins).
     * - A phone returning from airplane mode sends its lastSeq and receives only what it missed,
     *   in ascending serverSeq order, with no gaps and no manual refresh.
     * - We ALWAYS send one SYNC_BATCH even when the list is empty so the client knows sync finished.
     * - Clients deduplicate by msgId, so any overlap with concurrent live deliveries is harmless.
     */
    @Override
    public void syncOnConnect(ClientSession s, long afterSeq) {
        List<Message> missed = store.messagesForUser(s.userId(), Math.max(0L, afterSeq));
        s.send(Message.syncBatch(missed));
    }
}
