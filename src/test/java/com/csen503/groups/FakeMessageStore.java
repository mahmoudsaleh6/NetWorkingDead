package com.csen503.groups;

import com.csen503.model.Message;
import com.csen503.storage.MessageStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Minimal store kept in lists and maps. */
class FakeMessageStore implements MessageStore {
    final List<Message> saved = new ArrayList<>();
    final Map<String, List<String>> groups = new HashMap<>();

    public synchronized Message findByMsgId(String id) {
        return saved.stream().filter(m -> m.msgId().equals(id)).findFirst().orElse(null);
    }
    public synchronized void save(Message m) { saved.add(m); }
    public synchronized long maxSeq() { return saved.stream().mapToLong(Message::serverSeq).max().orElse(0); }
    public synchronized List<Message> messagesForUser(String u, long after) {
        return saved.stream().filter(m -> m.serverSeq() > after).filter(m -> m.groupId() != null
                ? groupMembers(m.groupId()).contains(u) : u.equals(m.to()) || u.equals(m.from())).toList();
    }
    public void saveGroup(String g, String creator, List<String> members) { groups.put(g, members); }
    public List<String> groupMembers(String g) { return groups.getOrDefault(g, List.of()); }
    public List<String> groupsOf(String u) { return List.of(); }
    public boolean createUser(String u, String h) { return true; }
    public String passwordHash(String u) { return null; }
    public List<String> allUsers() { return List.of(); }
    public void saveToken(String t, String u) { }
    public String userForToken(String t) { return null; }
    public void close() { }
}
