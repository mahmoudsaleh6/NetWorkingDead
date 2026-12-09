package com.csen503.auth;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.core.ChatException;
import com.csen503.storage.InMemoryMessageStore;
import org.junit.jupiter.api.Test;

class DefaultAuthServiceTest {
    @Test
    void registerLoginAndHashing() throws Exception {
        InMemoryMessageStore store = new InMemoryMessageStore();
        DefaultAuthService auth = new DefaultAuthService(store);
        assertEquals("alice", auth.userForToken(auth.register("alice", "pass1")));
        assertEquals("alice", auth.userForToken(auth.login("alice", "pass1")));
        assertThrows(ChatException.class, () -> auth.login("alice", "wrong"));
        assertThrows(ChatException.class, () -> auth.login("nobody", "pass1"));
        assertThrows(ChatException.class, () -> auth.register("alice", "other"));
        assertTrue(store.passwordHash("alice").startsWith("$2a$"), "BCrypt hash, not plain text");
    }
}
