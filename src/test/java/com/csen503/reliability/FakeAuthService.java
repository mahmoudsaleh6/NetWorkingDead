package com.csen503.reliability;

import com.csen503.auth.AuthService;
import com.csen503.core.ChatException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Fake AuthService for InboundDispatcher unit tests. */
class FakeAuthService implements AuthService {
    private final Set<String> users = new TreeSet<>();

    synchronized void addUsers(String... names) {
        for (String n : names) users.add(n);
    }

    @Override
    public String register(String username, String password) throws ChatException {
        addUsers(username);
        return "tok-" + username;
    }

    @Override
    public String login(String username, String password) throws ChatException {
        if (!userExists(username)) throw new ChatException("unknown user");
        return "tok-" + username;
    }

    @Override
    public String userForToken(String token) {
        if (token != null && token.startsWith("tok-")) return token.substring(4);
        return null;
    }

    @Override
    public synchronized boolean userExists(String username) {
        return users.contains(username);
    }

    @Override
    public synchronized List<String> allUsers() {
        return List.copyOf(users);
    }
}
