package net.norns.remotecontrol;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLSocket;

final class Controller implements Closeable {
    interface Screen {
        void status(String status);
        void frame(int revision, Bitmap bitmap);
        void ended(String reason);
    }

    private final Handler main;
    private final Protocol.Invitation invite;
    private final String clientName;
    private final Screen screen;
    private final ArrayBlockingQueue<Protocol.Touch> outgoing = new ArrayBlockingQueue<>(4);
    private final AtomicReference<Preview> queued = new AtomicReference<>();
    private Socket connection;
    private Thread writer;
    private volatile boolean closed;
    private volatile boolean authorized;

    Controller(Handler main, Protocol.Invitation invite, String clientName, Screen screen) {
        this.main = main;
        this.invite = invite;
        this.clientName = clientName;
        this.screen = screen;
    }

    void start() {
        new Thread(this::read, "controller-reader").start();
    }

    boolean send(Protocol.Touch touch) {
        return authorized && !closed && outgoing.offer(touch);
    }

    private void read() {
        String result = "会话已断开";
        try (Socket transport = new Socket()) {
            synchronized (this) {
                if (closed) return;
                connection = transport;
            }
            transport.connect(new InetSocketAddress(invite.host, invite.port), 6500);
            transport.setTcpNoDelay(true);
            transport.setSoTimeout(18000);
            try (SSLSocket socket = (SSLSocket) Tls.client(invite.pin).getSocketFactory()
                    .createSocket(transport, invite.host, invite.port, true)) {
                socket.startHandshake();
                DataOutputStream output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                output.writeUTF(Protocol.VERSION);
                output.writeUTF(invite.secret);
                output.writeUTF(clientName);
                output.flush();
                synchronized (this) {
                    if (closed) return;
                    writer = new Thread(() -> write(output), "controller-writer");
                    writer.start();
                }
                readMessages(new DataInputStream(new BufferedInputStream(socket.getInputStream())));
            }
        } catch (javax.net.ssl.SSLException error) {
            android.util.Log.i("SharedControl", "Client TLS connection ended: " + error.getClass().getSimpleName());
            if (!authorized) result = "TLS 连接失败，请向受控端重新获取邀请";
        } catch (Exception error) {
            if (!authorized) result = "连接未获批准或已断开，请检查邀请和私网";
        } finally {
            String message = result;
            close();
            main.post(() -> screen.ended(message));
        }
    }

    private void readMessages(DataInputStream input) throws IOException {
        while (!closed) {
            switch (input.readUnsignedByte()) {
                case Protocol.WAITING:
                    status("等待受控端逐台批准");
                    break;
                case Protocol.APPROVED:
                    authorized = true;
                    status("已批准 · 等待画面");
                    break;
                case Protocol.FRAME:
                    if (!authorized) throw new IOException("Frame before consent");
                    int revision = input.readInt();
                    int size = input.readInt();
                    if (size < 1 || size > Protocol.MAX_FRAME) throw new IOException("Invalid frame size");
                    byte[] data = new byte[size];
                    input.readFully(data);
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, size, bounds);
                    if (bounds.outWidth < 1 || bounds.outWidth > 1024
                            || bounds.outHeight < 1 || bounds.outHeight > 1024) {
                        throw new IOException("Unsupported frame dimensions");
                    }
                    Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, size);
                    if (bitmap == null) throw new IOException("Invalid JPEG");
                    enqueuePreview(new Preview(revision, bitmap));
                    break;
                case Protocol.RESULT:
                    readResult(input.readUnsignedByte());
                    break;
                case Protocol.PING:
                    break;
                default:
                    throw new IOException("Unknown message");
            }
        }
    }

    private void readResult(int result) {
        switch (result) {
            case Protocol.ACCEPTED:
                status("手势已完成");
                break;
            case Protocol.BUSY:
                status("受控端正忙 · 请重新操作");
                break;
            case Protocol.CANCELED:
                status("手势被 Android 取消");
                break;
            case Protocol.STALE_VIEW:
                status("画面已变化 · 请重新操作");
                break;
            default:
                status("受控端未执行手势");
        }
    }

    private void enqueuePreview(Preview preview) {
        Preview replaced = queued.getAndSet(preview);
        if (replaced != null) {
            replaced.bitmap.recycle();
            return;
        }
        main.post(() -> {
            Preview next = queued.getAndSet(null);
            if (next != null) {
                if (closed) next.bitmap.recycle();
                else screen.frame(next.revision, next.bitmap);
            }
        });
    }

    private void write(DataOutputStream output) {
        try {
            while (!closed) {
                outgoing.take().write(output);
                output.flush();
            }
        } catch (IOException | InterruptedException failure) {
            close();
        }
    }

    private void status(String status) {
        main.post(() -> {
            if (!closed) screen.status(status);
        });
    }

    @Override public void close() {
        Socket socket;
        synchronized (this) {
            if (closed) return;
            closed = true;
            authorized = false;
            socket = connection;
            if (writer != null && writer != Thread.currentThread()) writer.interrupt();
            outgoing.clear();
        }
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // The reader's try-with-resources also closes this socket.
            }
        }
    }

    private static final class Preview {
        final int revision;
        final Bitmap bitmap;
        Preview(int revision, Bitmap bitmap) {
            this.revision = revision;
            this.bitmap = bitmap;
        }
    }
}
