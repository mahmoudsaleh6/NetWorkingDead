// OWNER: M3
package com.csen503.groups;

import com.csen503.auth.AuthService;
import com.csen503.core.ChatException;
import com.csen503.model.Message;
import com.csen503.storage.MessageStore;
import java.util.List;
import java.util.TreeSet;

/**
 * Creates groups and answers membership questions.
 * MAIN DESIGN DECISION: a group message is stored ONCE with a groupId; the router fans it out to the members
 * who are online, and offline members get it through the normal resync (messagesForUser includes their groups).
 * Group messages carry groupId and 1-on-1 messages carry "to", so the two can never mix.
 */
public class DefaultGroupService implements GroupService {
    private final MessageStore store;
    private final AuthService auth;

    public DefaultGroupService(MessageStore store, AuthService auth) {
        this.store = store;
        this.auth = auth;
    }

    /** synchronized: two people creating the same group id at the same instant must not both succeed. */
    @Override
    public synchronized Message createGroup(String creator, String msgId, String groupId, List<String> members,
                                            long timestampMs) throws ChatException {
        if (groupId == null || !groupId.matches("[A-Za-z0-9_-]{3,32}")) {
            throw new ChatException("group name: 3-32 letters, digits, _ or -");
        }
        TreeSet<String> set = new TreeSet<>(); // sorted, no repeats
        set.add(creator);
        for (String m : members) {
            if (m == null || !auth.userExists(m)) throw new ChatException("unknown user: " + m);
            set.add(m);
        }
        if (set.size() < 3) throw new ChatException("a group needs at least 3 members");

        List<String> sorted = List.copyOf(set);
        List<String> existing = store.groupMembers(groupId);
        if (existing.isEmpty()) {
            store.saveGroup(groupId, creator, sorted);
        } else if (!new TreeSet<>(existing).equals(set)) {
            throw new ChatException("group already exists");
        } // same members = the client retried after a lost ACK: answer the same way again (idempotent)
        return Message.groupInfo(msgId, creator, groupId, sorted, timestampMs);
    }

    @Override
    public boolean isMember(String groupId, String username) {
        return members(groupId).contains(username);
    }

    @Override
    public List<String> members(String groupId) {
        return store.groupMembers(groupId);
    }
}
