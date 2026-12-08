package com.csen503.routing;
import com.csen503.model.Message;
public interface MessageRouter {            // FROZEN
    /** Deliver a STORED message (serverSeq > 0) to every live session that may see it, and to nobody else. Non-blocking. */
    void route(Message stored);
}
