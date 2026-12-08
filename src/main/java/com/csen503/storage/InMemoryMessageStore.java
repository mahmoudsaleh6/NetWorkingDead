// OWNER: M4
package com.csen503.storage;

import com.csen503.model.Message;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Non-persistent store, for tests and the persistence benchmark. Everything is lost when the server stops. */
public class InMemoryMessageStore implements MessageStore {
    private final TreeMap<Long, Message> bySeq = new TreeMap<>(); // sorted, so "everything after N" is a tailMap
    private final Map<String, Message> byMsgId = new HashMap<>();
    private final Map<String, List<String>> groups = new TreeMap<>();
    private final Map<String, String> users = new TreeMap<>();
    private final Map<String, String> tokens = new HashMap<>();

    public InMemoryMessageStore() {
    }

    @Override
    public synchronized Message findByMsgId(String msgId) {
        return byMsgId.get(msgId);
    }

    @Override
    public synchronized void save(Message m) {
        bySeq.put(m.serverSeq(), m);
        byMsgId.put(m.msgId(), m);
    }

    @Override
    public synchronized long maxSeq() {
        return bySeq.isEmpty() ? 0 : bySeq.lastKey();
    }

    @Override
    public synchronized List<Message> messagesForUser(String username, long afterSeq) {
        List<Message> out = new ArrayList<>();
        for (Message m : bySeq.tailMap(afterSeq, false).values()) {
            boolean visible = m.groupId() != null
                    ? groupMembers(m.groupId()).contains(username)
                    : username.equals(m.to()) || username.equals(m.from());
            if (visible) out.add(m);
        }
        return out;
    }

    @Override
    public synchronized void saveGroup(String groupId, String creator, List<String> members) {
        groups.put(groupId, members.stream().sorted().toList());
    }

    @Override
    public synchronized List<String> groupMembers(String groupId) {
        return groups.getOrDefault(groupId, List.of());
    }

    @Override
    public synchronized List<String> groupsOf(String username) {
        return groups.keySet().stream().filter(g -> groups.get(g).contains(username)).toList();
    }

    @Override
    public synchronized boolean createUser(String username, String passwordHash) {
        return users.putIfAbsent(username, passwordHash) == null;
    }

    @Override
    public synchronized String passwordHash(String username) {
        return username == null ? null : users.get(username);
    }

    @Override
    public synchronized List<String> allUsers() {
        return List.copyOf(users.keySet());
    }

    @Override
    public synchronized void saveToken(String token, String username) {
        tokens.put(token, username);
    }

    @Override
    public synchronized String userForToken(String token) {
        return tokens.get(token);
    }

    @Override
    public void close() {
        // nothing to close
    }
}
