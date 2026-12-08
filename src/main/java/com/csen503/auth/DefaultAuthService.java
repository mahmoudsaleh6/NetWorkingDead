// OWNER: M4
package com.csen503.auth;

import com.csen503.core.ChatException;
import com.csen503.storage.MessageStore;
import java.util.List;

/** Registration, login and tokens. */
public class DefaultAuthService implements AuthService {
    private final MessageStore store;

    public DefaultAuthService(MessageStore store) {
        this.store = store;
    }

    @Override
    public String register(String username, String password) throws ChatException {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public String login(String username, String password) throws ChatException {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public String userForToken(String token) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public boolean userExists(String username) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public List<String> allUsers() {
        throw new UnsupportedOperationException("TODO M4");
    }
}
