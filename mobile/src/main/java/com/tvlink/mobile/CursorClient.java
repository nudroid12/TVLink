package com.tvlink.mobile;

import java.io.*;
import java.net.*;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.function.Consumer;

/** One authenticated connection, with bounded/coalesced input and an idle heartbeat. */
final class CursorClient implements AutoCloseable {
    private final ArrayDeque<Command> commands = new ArrayDeque<>();
    private final Consumer<String> failure;
    private volatile Socket socket;
    private volatile boolean closed;
    private final Thread worker;

    CursorClient(String host, String token, Runnable ready, Consumer<String> failure) {
        this.failure = failure;
        worker = new Thread(() -> run(host, token, ready), "TVLink cursor");
        worker.start();
    }

    synchronized void command(String action, float x, float y) {
        if (closed) return;
        Command last = commands.peekLast();
        if ("MOVE".equals(action) && last != null && action.equals(last.action)) {
            last.x = Math.max(-1f, Math.min(1f, last.x + x));
            last.y = Math.max(-1f, Math.min(1f, last.y + y));
        } else if (commands.size() < 32) {
            commands.add(new Command(action, x, y));
        }
        notifyAll();
    }

    private void run(String host, String token, Runnable ready) {
        try {
            Socket raw = new Socket();
            socket = raw;
            if (closed) return;
            raw.connect(new InetSocketAddress(LinkNetwork.resolve(host, token), 47834), 5000);
            if (closed) return;
            try (javax.net.ssl.SSLSocket tls = TransferTls.wrap(TransferTls.client(), raw, true)) {
                socket = tls;
                if (closed) return;
                tls.setSoTimeout(5000);
                DataInputStream in = new DataInputStream(new BufferedInputStream(tls.getInputStream()));
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(tls.getOutputStream()));
                String binding = TransferTls.binding(tls, true);
                String nonce = UUID.randomUUID().toString();
                out.writeUTF(nonce);
                out.flush();
                if (!LinkNetwork.matches(LinkNetwork.sign(token, "cursor-server", binding + ":" + nonce), in.readUTF())) {
                    throw new IOException("TV cursor pairing did not match.");
                }
                String challenge = in.readUTF();
                out.writeUTF(LinkNetwork.sign(token, "cursor-client", binding + ":" + challenge));
                out.flush();
                String result = in.readUTF();
                if (!"OK".equals(result)) throw new IOException(result);
                ready.run();
                while (!closed) {
                    Command command;
                    synchronized (this) {
                        if (commands.isEmpty() && !closed) wait(1000);
                        if (closed) break;
                        command = commands.poll();
                    }
                    if (command == null) command = new Command("PING", 0, 0);
                    int retries = 0;
                    do {
                        out.writeUTF(command.action);
                        out.writeFloat(command.x);
                        out.writeFloat(command.y);
                        out.flush();
                        result = in.readUTF();
                        if ("BUSY".equals(result)) {
                            if (++retries > 60) throw new IOException("TV gesture did not finish.");
                            Thread.sleep(30);
                        }
                    } while ("BUSY".equals(result) && !closed);
                    if (!"OK".equals(result) && !closed) throw new IOException(result);
                }
            }
        } catch (IOException | InterruptedException | RuntimeException error) {
            if (!closed) failure.accept("Cursor unavailable. Update TVLink on the TV and enable TVLink Cursor in TV Accessibility settings."
                    + ("TV cannot perform this gesture.".equals(error.getMessage())
                    ? "\nThis TV rejected pointer clicks or scrolling." : ""));
        } finally {
            close();
        }
    }

    @Override public synchronized void close() {
        closed = true;
        commands.clear();
        notifyAll();
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        worker.interrupt();
    }

    private static final class Command {
        final String action;
        float x;
        float y;
        Command(String action, float x, float y) {
            this.action = action;
            this.x = x;
            this.y = y;
        }
    }
}
