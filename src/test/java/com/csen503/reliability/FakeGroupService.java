package com.csen503.reliability;

import com.csen503.core.ChatException;
import com.csen503.groups.GroupService;
import com.csen503.model.Message;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Fake GroupService for InboundDispatcher unit tests. */
class FakeGroupService implements GroupService {
    private final Map<String, List<String>> groups = new HashMap<>();

    synchronized void addGroup(String groupId, List<String> members) {
        groups.put(groupId, List.copyOf(members));
    }

    @Override
    public synchronized Message createGroup(String creator, String msgId, String groupId,
                                            List<String> members, long timestampMs) throws ChatException {
        TreeSet<String> all = new TreeSet<>(members);
        all.add(creator);
        if (all.size() < 3) {
            throw new ChatException("a group needs at least 3 members");
        }
        List<String> sorted = List.copyOf(all);
        groups.put(groupId, sorted);
        return Message.groupInfo(msgId, creator, groupId, sorted, timestampMs);
    }

    @Override
    public synchronized boolean isMember(String groupId, String username) {
        return groups.getOrDefault(groupId, List.of()).contains(username);
    }

    @Override
    public synchronized List<String> members(String groupId) {
        return groups.getOrDefault(groupId, List.of());
    }
}
