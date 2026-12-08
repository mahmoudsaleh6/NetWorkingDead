package com.csen503.storage;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.model.Message;
import com.csen503.model.MessageType;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The same rules checked for every store, so memory and SQLite behave identically. */
abstract class MessageStoreContractTest {
    MessageStore store;

    abstract MessageStore newStore() throws Exception;

    @BeforeEach
    void open() throws Exception {
        store = newStore();
    }

    @AfterEach
    void shut() {
        store.close();
    }

    static Message chat(long seq, String from, String to, String group) {
        return new Message(MessageType.CHAT, from + "-1-" + seq, seq, from, to, group, "b'\"\n" + seq, 5,
                null, null, null, 0, null, null, null);
    }

    static List<Long> seqs(MessageStore s, String user, long after) {
        return s.messagesForUser(user, after).stream().map(Message::serverSeq).toList();
    }

    @Test
    void savesAndFindsTheExactMessage() {
        assertEquals(0, store.maxSeq());
        Message m = chat(1, "alice", "bob", null);
        Message info = Message.groupInfo("alice-1-2", "alice", "team", List.of("alice", "bob", "carol"), 5).withSeq(2);
        store.save(m);
        store.save(info);
        assertEquals(m, store.findByMsgId("alice-1-1"));
        assertEquals(info, store.findByMsgId("alice-1-2"));
        assertNull(store.findByMsgId("nope"));
        assertEquals(2, store.maxSeq());
    }

    @Test
    void usersSeeOnlyTheirMessages() {
        store.saveGroup("team", "alice", List.of("alice", "bob", "carol"));
        store.save(chat(1, "alice", "bob", null));
        store.save(chat(2, "alice", null, "team"));
        store.save(chat(3, "dave", "alice", null));
        assertEquals(List.of(1L, 2L, 3L), seqs(store, "alice", 0));
        assertEquals(List.of(2L, 3L), seqs(store, "alice", 1));
        assertEquals(List.of(2L), seqs(store, "carol", 0));
        assertEquals(List.of(3L), seqs(store, "dave", 0));
        assertEquals(List.of("team"), store.groupsOf("bob"));
        assertTrue(store.groupMembers("none").isEmpty());
    }

    @Test
    void usersAndTokens() {
        assertTrue(store.createUser("bob", "h1"));
        assertTrue(store.createUser("alice", "h2"));
        assertFalse(store.createUser("bob", "h3"));
        assertEquals("h1", store.passwordHash("bob"));
        assertNull(store.passwordHash("nobody"));
        assertEquals(List.of("alice", "bob"), store.allUsers());
        store.saveToken("t", "bob");
        assertEquals("bob", store.userForToken("t"));
        assertNull(store.userForToken("x"));
    }
}
