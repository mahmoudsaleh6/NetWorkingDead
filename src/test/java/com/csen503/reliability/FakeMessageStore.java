package com.csen503.reliability;

import com.csen503.model.Message;
import com.csen503.storage.MessageStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * In-memory fake of MessageStore for M2 unit tests (stays strictly inside com.csen503.reliability).
 * Thread-safe and implements the exact filtering semantics specified by the shared contract.
 */
class FakeMessageStore implements MessageStore {
    private final List<Message> saved = new ArrayList<>();
    private final Map<String, Message> byMsgId = new HashMap<>();
    private final Map<String, List<String>> groups = new HashMap<>();

    @Override
    public synchronized Message findByMsgId(String msgId) {
        return byMsgId.get(msgId);
    }

    @Override
    public synchronized void save(Message m) {
        saved.add(m);
        byMsgId.put(m.msgId(), m);
    }

    @Override
    public synchronized long maxSeq() {
        return saved.stream().mapToLong(Message::serverSeq).max().orElse(0L);
    }

    @Override
    public synchronized List<Message> messagesForUser(String username, long afterSeq) {
        return saved.stream()
                .filter(m -> m.serverSeq() > afterSeq)
                .filter(m -> m.groupId() != null
                        ? groupMembers(m.groupId()).contains(username)
                        : username.equals(m.from()) || username.equals(m.to()))
                .sorted(Comparator.comparingLong(Message::serverSeq))
                .toList();
    }

    @Override
    public synchronized void saveGroup(String groupId, String creator, List<String> members) {
        groups.put(groupId, List.copyOf(members));
    }

    @Override
    public synchronized List<String> groupMembers(String groupId) {
        return groups.getOrDefault(groupId, List.of());
    }

    @Override
    public synchronized List<String> groupsOf(String username) {
        return groups.entrySet().stream()
                .filter(e -> e.getValue().contains(username))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    @Override
    public boolean createUser(String username, String passwordHash) {
        return true;
    }

    @Override
    public String passwordHash(String username) {
        return null;
    }

    @Override
    public List<String> allUsers() {
        return List.of();
    }

    @Override
    public void saveToken(String token, String username) {
    }

    @Override
    public String userForToken(String token) {
        return null;
    }

    @Override
    public void close() {
    }

    synchronized int size() {
        return saved.size();
    }
}
