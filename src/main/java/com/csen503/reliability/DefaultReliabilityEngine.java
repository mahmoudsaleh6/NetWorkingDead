// OWNER: M2
package com.csen503.reliability;

import com.csen503.core.ClientSession;
import com.csen503.model.Message;
import com.csen503.storage.MessageStore;

/** De-duplicates, numbers and stores messages; resyncs reconnecting clients. */
public class DefaultReliabilityEngine implements ReliabilityEngine {
    private final MessageStore store;

    public DefaultReliabilityEngine(MessageStore store) {
        this.store = store;
    }

    @Override
    public Accepted accept(Message m) {
        throw new UnsupportedOperationException("TODO M2");
    }

    @Override
    public void syncOnConnect(ClientSession s, long afterSeq) {
        throw new UnsupportedOperationException("TODO M2");
    }
}
