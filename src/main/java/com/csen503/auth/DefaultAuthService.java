// OWNER: M4
package com.csen503.auth;

import com.csen503.codec.MessageValidator;
import com.csen503.core.ChatException;
import com.csen503.storage.MessageStore;
import java.util.List;
import java.util.UUID;
import org.mindrot.jbcrypt.BCrypt;

/**
 * Registration, login and tokens.
 * WHY BCRYPT: it adds a random salt (equal passwords get different hashes) and is slow on purpose, so a stolen
 * database cannot be guessed quickly. The password itself is never stored, logged or forwarded.
 */
public class DefaultAuthService implements AuthService {
    private final MessageStore store;

    public DefaultAuthService(MessageStore store) {
        this.store = store;
    }

    @Override
    public String register(String username, String password) throws ChatException {
        MessageValidator.validateCredentials(username, password);
        String hash = BCrypt.hashpw(password, BCrypt.gensalt(10));
        if (!store.createUser(username, hash)) throw new ChatException("username taken");
        return newToken(username);
    }

    /** Same error for "no such user" and "wrong password", so the error does not say which one was wrong. */
    @Override
    public String login(String username, String password) throws ChatException {
        String hash = store.passwordHash(username);
        if (hash == null || !BCrypt.checkpw(password, hash)) throw new ChatException("invalid username or password");
        return newToken(username);
    }

    /** Tokens are stored, so phones reconnect silently even after a server restart. */
    private String newToken(String username) {
        String token = UUID.randomUUID().toString();
        store.saveToken(token, username);
        return token;
    }

    @Override
    public String userForToken(String token) {
        return store.userForToken(token);
    }

    @Override
    public boolean userExists(String username) {
        return store.passwordHash(username) != null;
    }

    @Override
    public List<String> allUsers() {
        return store.allUsers();
    }
}
