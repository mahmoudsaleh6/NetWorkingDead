package com.csen503.storage;
import com.csen503.model.Message;
import java.util.List;
public interface MessageStore {             // FROZEN, thread-safe, every write durable when the method returns
    Message findByMsgId(String msgId);                        // null if absent
    void save(Message m);                                     // m.serverSeq() > 0; CHAT or GROUP_INFO
    long maxSeq();                                            // 0 if empty
    /** 1-on-1 messages where from==user or to==user, PLUS every group message/GROUP_INFO of groups the user
     *  is a member of; only serverSeq > afterSeq; ascending serverSeq; no duplicates. */
    List<Message> messagesForUser(String username, long afterSeq);
    void saveGroup(String groupId, String creator, List<String> members);
    List<String> groupMembers(String groupId);                // empty if none
    List<String> groupsOf(String username);
    boolean createUser(String username, String passwordHash); // false if username exists
    String passwordHash(String username);                     // null if absent
    List<String> allUsers();                                  // sorted
    void saveToken(String token, String username);
    String userForToken(String token);                        // null if absent
    void close();
}
