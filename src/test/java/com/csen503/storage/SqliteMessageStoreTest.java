package com.csen503.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteMessageStoreTest extends MessageStoreContractTest {
    @TempDir
    Path dir;

    @Override
    MessageStore newStore() {
        return new SqliteMessageStore(dir.resolve("sub/chat.db").toString());
    }

    @Test
    void everythingSurvivesARestart() {
        store.createUser("alice", "h");
        store.saveToken("t", "alice");
        store.saveGroup("team", "alice", List.of("alice", "bob", "carol"));
        store.save(chat(1, "alice", null, "team"));
        store.close();
        store = newStore();
        assertEquals(1, store.maxSeq());
        assertEquals(List.of(1L), seqs(store, "bob", 0));
        assertEquals("h", store.passwordHash("alice"));
        assertEquals("alice", store.userForToken("t"));
    }
}
