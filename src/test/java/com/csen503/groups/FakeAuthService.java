package com.csen503.groups;

import com.csen503.auth.AuthService;
import java.util.List;

/** Knows a fixed list of users. */
class FakeAuthService implements AuthService {
    private final List<String> users;

    FakeAuthService(String... users) {
        this.users = List.of(users);
    }

    public String register(String u, String p) { return "t"; }
    public String login(String u, String p) { return "t"; }
    public String userForToken(String t) { return null; }
    public boolean userExists(String u) { return users.contains(u); }
    public List<String> allUsers() { return users; }
}
