package com.csen503.routing;

import com.csen503.groups.GroupService;
import com.csen503.model.Message;
import java.util.List;

/** One group "team" = alice, bob, carol. */
class FakeGroupService implements GroupService {
    public Message createGroup(String creator, String msgId, String groupId, List<String> members, long ts) {
        return Message.groupInfo(msgId, creator, groupId, members, ts);
    }
    public boolean isMember(String g, String u) { return members(g).contains(u); }
    public List<String> members(String g) { return "team".equals(g) ? List.of("alice", "bob", "carol") : List.of(); }
}
