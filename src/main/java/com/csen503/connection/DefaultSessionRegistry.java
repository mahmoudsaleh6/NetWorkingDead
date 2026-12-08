// OWNER: Mahmoud
package com.csen503.connection;

import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import java.util.List;

/** Thread-safe list of who is connected right now. */
public class DefaultSessionRegistry implements SessionRegistry {
    public DefaultSessionRegistry() {
    }

    @Override
    public void register(ClientSession s) {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public void unregister(ClientSession s) {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public List<ClientSession> sessionsFor(String userId) {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public List<ClientSession> all() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    @Override
    public int activeCount() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }
}
