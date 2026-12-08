package com.csen503.codec;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.core.ChatException;
import com.csen503.model.Message;
import java.util.List;
import org.junit.jupiter.api.Test;

class MessageValidatorTest {
    private static Message in(String type, String id, String to, String group, String body, long ts, List<String> members) {
        return new Message(type, id, 0, null, to, group, body, ts, null, null, null, 0, members, null, null);
    }

    private static Message login(String type, String user, String pw, String token, long lastSeq) {
        return new Message(type, null, 0, null, null, null, null, 0, user, pw, token, lastSeq, null, null, null);
    }

    @Test
    void inboundRules() throws Exception {
        MessageValidator.validateInbound(in("CHAT", "a-1", "bob", null, "  hi \n ", 1, null)); // spaces around text are fine
        MessageValidator.validateInbound(in("CHAT", "a-1", null, "team", "😀".repeat(5000), 1, null));
        MessageValidator.validateInbound(in("GROUP_CREATE", "a-1", null, "team", null, 1, List.of("bob")));
        for (Message bad : List.of(
                in("CHAT", null, "bob", null, "x", 1, null), in("CHAT", "a".repeat(101), "bob", null, "x", 1, null),
                in("CHAT", "a-1", null, null, "x", 1, null), in("CHAT", "a-1", "bob", "team", "x", 1, null),
                in("CHAT", "a-1", "bob", null, null, 1, null), in("CHAT", "a-1", "bob", null, "", 1, null),
                in("CHAT", "a-1", "bob", null, "   ", 1, null), in("CHAT", "a-1", "bob", null, " \n\t ", 1, null),
                in("CHAT", "a-1", "bob", null, "x".repeat(5001), 1, null), in("CHAT", "a-1", "bob", null, "x", 0, null),
                in("GROUP_CREATE", "a-1", null, "team", null, 1, List.of()), in("PING", "a-1", "bob", null, "x", 1, null))) {
            assertThrows(ChatException.class, () -> MessageValidator.validateInbound(bad), bad.toString());
        }
    }

    @Test
    void loginRules() throws Exception {
        MessageValidator.validateLogin(login("REGISTER", "alice_1", "pass", null, 0));
        MessageValidator.validateLogin(login("LOGIN", "alice", "x", null, 0));
        MessageValidator.validateLogin(login("LOGIN", null, null, "token", 7));
        for (Message bad : List.of(login("REGISTER", "al", "pass", null, 0), login("REGISTER", "a-b-c", "pass", null, 0),
                login("REGISTER", "alice", "abc", null, 0), login("LOGIN", "alice", null, null, 0),
                login("LOGIN", null, null, " ", 0), login("LOGIN", null, null, "t", -1), login("CHAT", "alice", "pass", null, 0))) {
            assertThrows(ChatException.class, () -> MessageValidator.validateLogin(bad), bad.toString());
        }
    }
}
