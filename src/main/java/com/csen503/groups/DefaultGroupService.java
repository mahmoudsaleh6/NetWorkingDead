// OWNER: M3
package com.csen503.groups;

import com.csen503.auth.AuthService;
import com.csen503.core.ChatException;
import com.csen503.model.Message;
import com.csen503.storage.MessageStore;
import java.util.List;

/** Creates groups and answers membership questions. */
public class DefaultGroupService implements GroupService {
    private final MessageStore store;
    private final AuthService auth;

    public DefaultGroupService(MessageStore store, AuthService auth) {
        this.store = store;
        this.auth = auth;
    }

    @Override
    public Message createGroup(String creator, String msgId, String groupId, List<String> members, long timestampMs) throws ChatException {
        throw new UnsupportedOperationException("TODO M3");
    }

    @Override
    public boolean isMember(String groupId, String username) {
        throw new UnsupportedOperationException("TODO M3");
    }

    @Override
    public List<String> members(String groupId) {
        throw new UnsupportedOperationException("TODO M3");
    }
}
