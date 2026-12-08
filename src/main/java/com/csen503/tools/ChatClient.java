// OWNER: M3
package com.csen503.tools;

import com.csen503.model.Message;
import java.util.List;
import java.util.function.Consumer;

/** Java chat client used by the integration tests and benchmarks (contract 10). */
public class ChatClient implements AutoCloseable {
    private final String baseUrl;
    private final String protocol;

    public ChatClient(String baseUrl, String protocol) {
        this.baseUrl = baseUrl;
        this.protocol = protocol;
    }

    public void register(String username, String password) throws Exception {
        throw new UnsupportedOperationException("TODO M3");
    }

    public void login(String username, String password) throws Exception {
        throw new UnsupportedOperationException("TODO M3");
    }

    public String sendTo(String to, String body) {
        throw new UnsupportedOperationException("TODO M3");
    }

    public String sendToGroup(String groupId, String body) {
        throw new UnsupportedOperationException("TODO M3");
    }

    public String createGroup(String groupId, List<String> members) {
        throw new UnsupportedOperationException("TODO M3");
    }

    public void sendRaw(Message m) {
        throw new UnsupportedOperationException("TODO M3");
    }

    public void onMessage(Consumer<Message> l) {
        throw new UnsupportedOperationException("TODO M3");
    }

    public void onRaw(Consumer<Message> l) {
        throw new UnsupportedOperationException("TODO M3");
    }

    public List<Message> received() {
        throw new UnsupportedOperationException("TODO M3");
    }

    public int pendingCount() {
        throw new UnsupportedOperationException("TODO M3");
    }

    public long lastSeq() {
        throw new UnsupportedOperationException("TODO M3");
    }

    public void disconnectAbruptly() {
        throw new UnsupportedOperationException("TODO M3");
    }

    public void reconnect() {
        throw new UnsupportedOperationException("TODO M3");
    }

    @Override
    public void close() {
        throw new UnsupportedOperationException("TODO M3");
    }
}
