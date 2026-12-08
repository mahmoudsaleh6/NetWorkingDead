package com.csen503.groups;
import com.csen503.core.ChatException;
import com.csen503.model.Message;
import java.util.List;
public interface GroupService {             // FROZEN
    /** Validates + saves the group, returns an UNSTORED GROUP_INFO message (serverSeq 0). Idempotent for retries. */
    Message createGroup(String creator, String msgId, String groupId, List<String> members, long timestampMs) throws ChatException;
    boolean isMember(String groupId, String username);
    List<String> members(String groupId);   // empty list if the group does not exist
}
