// OWNER: M4
package com.csen503.storage;

import com.csen503.model.Message;
import java.util.List;

/** Durable store backed by one SQLite file. */
public class SqliteMessageStore implements MessageStore {
    private final String dbPath;

    public SqliteMessageStore(String dbPath) {
        this.dbPath = dbPath;
    }

    @Override
    public Message findByMsgId(String msgId) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public void save(Message m) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public long maxSeq() {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public List<Message> messagesForUser(String username, long afterSeq) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public void saveGroup(String groupId, String creator, List<String> members) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public List<String> groupMembers(String groupId) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public List<String> groupsOf(String username) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public boolean createUser(String username, String passwordHash) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public String passwordHash(String username) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public List<String> allUsers() {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public void saveToken(String token, String username) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public String userForToken(String token) {
        throw new UnsupportedOperationException("TODO M4");
    }

    @Override
    public void close() {
        throw new UnsupportedOperationException("TODO M4");
    }
}
