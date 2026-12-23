package com.finops.worker.integration;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Passes connections on until {@link #silence()}. Then those that exist stay open, but nothing comes
 * through any more, as when the machine on the other side dies. New connections work. Toxiproxy
 * cannot do this: it closes the connections when it is repaired.
 */
final class SilentProxy {

    private static final class Connection {
        private volatile boolean silent;
    }

    private final List<Connection> connections = new CopyOnWriteArrayList<>();
    private final ServerSocket server;

    SilentProxy(String host, int port) throws IOException {
        server = new ServerSocket(0);
        Thread.startVirtualThread(() -> {
            while (true) {
                try {
                    Socket client = server.accept();
                    Socket target = new Socket(host, port);
                    Connection connection = new Connection();
                    connections.add(connection);
                    Thread.startVirtualThread(() -> pass(client, target, connection));
                    Thread.startVirtualThread(() -> pass(target, client, connection));
                } catch (IOException e) {
                    // the target is away: the client notices by itself
                }
            }
        });
    }

    int port() {
        return server.getLocalPort();
    }

    /** @return how many connections there were */
    int silence() {
        connections.forEach(connection -> connection.silent = true);
        int count = connections.size();
        connections.clear();
        return count;
    }

    private static void pass(Socket from, Socket to, Connection connection) {
        byte[] buffer = new byte[16_384];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            for (int length = in.read(buffer); length >= 0; length = in.read(buffer)) {
                if (!connection.silent) {
                    out.write(buffer, 0, length);
                }
            }
        } catch (SocketException e) {
            // closed by one of the two sides
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        if (!connection.silent) {
            close(from);
            close(to);
        }
    }

    private static void close(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // it is closed already
        }
    }
}
