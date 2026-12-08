package com.csen503.reliability;
import com.csen503.core.ClientSession;
import com.csen503.model.Message;
public interface ReliabilityEngine {        // FROZEN
    /** Dedup by msgId, else assign next serverSeq and STORE (durable) before returning. Thread-safe. */
    Accepted accept(Message m);
    /** Send ONE SYNC_BATCH with every stored message visible to s.userId() with serverSeq > afterSeq, ascending. */
    void syncOnConnect(ClientSession s, long afterSeq);
}
