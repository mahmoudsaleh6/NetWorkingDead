// OWNER: M3
package com.csen503.tools;

import com.csen503.model.Message;
import com.csen503.model.MessageType;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Terminal chat client (demo backup).
 * java -cp target/chat-server.jar com.csen503.tools.CliClient --server http://IP:8080 --protocol A --user alice --password pw12 [--register]
 */
public class CliClient {

    public static void main(String[] args) throws Exception {
        List<String> a = Arrays.asList(args);
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8); // Arabic needs UTF-8
        try (ChatClient c = new ChatClient(opt(a, "--server", "http://127.0.0.1:8080"), opt(a, "--protocol", "A"))) {
            c.onMessage(m -> out.println(format(m)));
            String user = opt(a, "--user", null);
            String password = opt(a, "--password", null);
            if (a.contains("--register")) c.register(user, password);
            else c.login(user, password);
            out.println("Connected. @user text | #group text | /group id user user | /history /offline /online /pending /quit");

            BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            for (String line; (line = in.readLine()) != null && !line.equals("/quit"); ) {
                int space = line.indexOf(' ');
                if (space > 1 && line.startsWith("@")) c.sendTo(line.substring(1, space), line.substring(space + 1));
                else if (space > 1 && line.startsWith("#")) c.sendToGroup(line.substring(1, space), line.substring(space + 1));
                else if (line.startsWith("/group ")) {
                    List<String> w = Arrays.asList(line.split(" +"));
                    if (w.size() > 2) c.createGroup(w.get(1), w.subList(2, w.size()));
                } else if (line.equals("/history")) c.received().forEach(m -> out.println(format(m)));
                else if (line.equals("/offline")) c.disconnectAbruptly();
                else if (line.equals("/online")) c.reconnect();
                else if (line.equals("/pending")) out.println(c.pendingCount() + " not ACKed yet");
                else out.println("unknown command");
            }
        }
    }

    private static String format(Message m) {
        String target = m.groupId() != null ? "#" + m.groupId() : m.to();
        String text = MessageType.GROUP_INFO.equals(m.type()) ? "(group created: " + m.members() + ")" : m.body();
        return "[seq " + m.serverSeq() + "] " + m.from() + " -> " + target + ": " + text;
    }

    /** Value after a flag, or the fallback. Also used by Bench. */
    static String opt(List<String> args, String name, String fallback) {
        int i = args.indexOf(name);
        return i >= 0 && i + 1 < args.size() ? args.get(i + 1) : fallback;
    }
}
