// OWNER: Mahmoud
package com.csen503.app;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Entry point of the server jar. */
public class Main {
    public static void main(String[] args) {
        Config cfg = Config.parseOrExit(args);
        ServerApp server = new ServerApp(cfg);
        server.start();
        // Hook so Ctrl+C closes the store and sockets cleanly.
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        int port = server.port();
        System.out.println("Chat server running. Protocols: " + cfg.protocols() + ", store: " + cfg.store());
        // Phones join with no configuration by typing one of these LAN URLs.
        for (String ip : lanAddresses()) {
            System.out.println("Join: http://" + ip + ":" + port + "/");
            System.out.println("Metrics page: http://" + ip + ":" + port + "/metrics.html");
            System.out.println("Metrics JSON: http://" + ip + ":" + port + "/metrics");
        }
    }

    /** Every non-loopback, site-local IPv4 address of every interface that is up. */
    static List<String> lanAddresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && a.isSiteLocalAddress()) {
                        out.add(a.getHostAddress());
                    }
                }
            }
        } catch (java.net.SocketException e) {
            System.err.println("Could not list network interfaces: " + e.getMessage());
        }
        return out;
    }
}
