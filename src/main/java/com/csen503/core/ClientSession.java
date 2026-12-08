package com.csen503.core;
import com.csen503.model.Message;
/** FROZEN. One live connection of one user (a user may have several: phone + laptop). */
public interface ClientSession {
    String id();            // unique per connection
    String userId();        // authenticated username
    String protocol();      // "A" or "B"
    void send(Message m);   // NON-BLOCKING: only enqueues. Safe to call from any thread.
    void close();           // idempotent, never throws, unregisters itself from the SessionRegistry
    void touch();           // "client is alive now" (any inbound frame/request)
    long lastSeenMs();      // last touch time (System.currentTimeMillis())
}
