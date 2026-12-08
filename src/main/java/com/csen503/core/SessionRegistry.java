package com.csen503.core;
import java.util.List;
/** FROZEN. Thread-safe registry of authenticated sessions. */
public interface SessionRegistry {
    void register(ClientSession s);
    void unregister(ClientSession s);                 // no-op if absent
    List<ClientSession> sessionsFor(String userId);   // snapshot copy, never null
    List<ClientSession> all();                        // snapshot copy, never null
    int activeCount();                                // number of registered sessions
}
