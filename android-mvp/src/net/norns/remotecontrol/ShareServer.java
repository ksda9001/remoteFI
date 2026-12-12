package net.norns.remotecontrol;

import android.os.Handler;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

final class ShareServer implements Closeable {
    interface Host {
        void changed();
        void disconnected(Peer peer);
        void gesture(Peer peer, Protocol.Touch touch);
        void failed(ShareServer server, String reason);
    }

    private final Handler main;
    private final Host host;
    private final String address;
    private final String secret = Protocol.token();
    private final Set<Peer> peers = new LinkedHashSet<>();
    private ServerSocket listener;
    private boolean closed;
    volatile String invitation;
    private volatile Protocol.Frame latest;

    ShareServer(Handler main, Host host, String address) {
        this.main = main;
        this.host = host;
        this.address = address;
    }

    void start() {
        new Thread(this::accept, "share-listener").start();
    }

    private void accept() {
        try {
            InetAddress ip = InetAddress.getByName(address);
            if (!Protocol.isPrivate(ip)) throw new IOException("Local private address required");
            Tls.Host identity = Tls.host();
            SSLSocketFactory tls = identity.context.getSocketFactory();
            try (ServerSocket server = new ServerSocket()) {
                synchronized (this) {
                    if (closed) return;
                    server.setReuseAddress(true);
                    server.bind(new InetSocketAddress(ip, Protocol.PORT), 8);
                    listener = server;
                    invitation = Protocol.VERSION + "/" + address + "/" + Protocol.PORT + "/"
                            + identity.fingerprint + "/" + secret;
                }
                main.post(host::changed);
                while (!server.isClosed()) acceptPeer(server.accept(), tls);
            }
        } catch (Exception error) {
            synchronized (this) {
                if (closed) return;
            }
            Log.w("SharedControl", "Unable to share on selected interface", error);
            main.post(() -> host.failed(this, "无法监听所选地址。请检查私网连接和端口。"));
        }
    }

    private synchronized void acceptPeer(Socket socket, SSLSocketFactory tls) {
        if (closed || peers.size() >= 8) {
            closeSocket(socket);
            return;
        }
        Peer peer = new Peer(socket);
        peers.add(peer);
        new Thread(() -> peer.read(tls), "share-peer-reader").start();
    }

    synchronized List<Peer> visiblePeers() {
        List<Peer> visible = new ArrayList<>();
        for (Peer peer : peers) if (peer.name != null && !peer.closed) visible.add(peer);
        return visible;
    }

    void frame(Protocol.Frame frame) {
        latest = frame;
        for (Peer peer : visiblePeers()) peer.signal();
    }

    @Override public void close() {
        List<Peer> detached;
        ServerSocket server;
        synchronized (this) {
            if (closed) return;
            closed = true;
            invitation = null;
            latest = null;
            server = listener;
            detached = new ArrayList<>(peers);
        }
        closeSocket(server);
        for (Peer peer : detached) peer.close();
    }

    private static void closeSocket(Closeable socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) {
            // Already torn down by the other socket loop.
        }
    }

    final class Peer implements Closeable {
        final UUID id = UUID.randomUUID();
        final Socket transport;
        final Object wake = new Object();
        final ArrayBlockingQueue<Integer> results = new ArrayBlockingQueue<>(12);
        final AtomicInteger pending = new AtomicInteger();
        volatile String name;
        volatile boolean approved;
        volatile boolean closed;

        Peer(Socket transport) { this.transport = transport; }

        String label() {
            return name + " · " + id.toString().substring(0, 4);
        }

        private void read(SSLSocketFactory tls) {
            try (SSLSocket socket = (SSLSocket) tls.createSocket(transport,
                    transport.getInetAddress().getHostAddress(), transport.getPort(), true)) {
                socket.setUseClientMode(false);
                socket.setSoTimeout(7000);
                socket.setTcpNoDelay(true);
                socket.startHandshake();
                DataInputStream input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                if (!Protocol.VERSION.equals(input.readUTF())
                        || !MessageDigest.isEqual(secret.getBytes(StandardCharsets.US_ASCII),
                        input.readUTF().getBytes(StandardCharsets.US_ASCII))) return;
                String label = input.readUTF().replaceAll("[\\p{C}\\p{Zl}\\p{Zp}]", " ").trim();
                if (label.isEmpty() || label.length() > 36) return;
                socket.setSoTimeout(0);
                name = label;
                main.post(host::changed);
                main.postDelayed(() -> {
                    if (!approved) close();
                }, 60000);
                new Thread(() -> write(socket), "share-peer-writer").start();
                long lastInput = 0;
                while (!closed) {
                    Protocol.Touch touch = Protocol.Touch.read(input);
                    if (!approved) return;
                    long now = System.nanoTime();
                    if (now - lastInput < 30_000_000) {
                        result(Protocol.BUSY);
                        continue;
                    }
                    lastInput = now;
                    if (pending.incrementAndGet() > 6) {
                        pending.decrementAndGet();
                        result(Protocol.BUSY);
                        continue;
                    }
                    main.post(() -> {
                        try {
                            if (!closed && approved) host.gesture(this, touch);
                        } finally {
                            pending.decrementAndGet();
                        }
                    });
                }
            } catch (IOException ignored) {
                // EOF, protocol error, and TLS failure all terminate the connection.
            } finally {
                close();
            }
        }

        private void write(SSLSocket socket) {
            try {
                DataOutputStream output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                output.writeByte(Protocol.WAITING);
                output.flush();
                boolean consentSent = false;
                Protocol.Frame sent = null;
                while (!closed) {
                    if (approved && !consentSent) {
                        output.writeByte(Protocol.APPROVED);
                        consentSent = true;
                    }
                    Integer result;
                    while ((result = results.poll()) != null) {
                        output.writeByte(Protocol.RESULT);
                        output.writeByte(result);
                    }
                    Protocol.Frame frame = latest;
                    if (consentSent && frame != null && frame != sent) {
                        output.writeByte(Protocol.FRAME);
                        output.writeInt(frame.revision);
                        output.writeInt(frame.jpeg.length);
                        output.write(frame.jpeg);
                        sent = frame;
                    }
                    output.writeByte(Protocol.PING);
                    output.flush();
                    synchronized (wake) {
                        if (!closed && (!approved || (sent == latest && results.isEmpty() && consentSent))) {
                            wake.wait(2500);
                        }
                    }
                }
            } catch (IOException | InterruptedException ignored) {
                // Closing the peer also unblocks its reader.
            } finally {
                close();
            }
        }

        void signal() {
            synchronized (wake) {
                wake.notifyAll();
            }
        }

        void result(int status) {
            if (!closed && !results.offer(status)) close();
            signal();
        }

        @Override public void close() {
            synchronized (ShareServer.this) {
                if (closed) return;
                closed = true;
                approved = false;
                peers.remove(this);
            }
            // TLS close sends a record. Abort the transport immediately and let its reader close TLS.
            closeSocket(transport);
            signal();
            main.post(() -> host.disconnected(this));
        }
    }
}
