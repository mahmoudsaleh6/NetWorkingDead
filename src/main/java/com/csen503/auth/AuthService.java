package com.csen503.auth;
import com.csen503.core.ChatException;
import java.util.List;
public interface AuthService {              // FROZEN
    String register(String username, String password) throws ChatException; // returns new token
    String login(String username, String password) throws ChatException;    // returns new token
    String userForToken(String token);      // null if unknown
    boolean userExists(String username);
    List<String> allUsers();                // sorted
}
