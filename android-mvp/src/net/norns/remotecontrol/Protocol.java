package net.norns.remotecontrol;

import android.util.Base64;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class Protocol {
    static final int PORT = 27182;
    static final int WAITING = 1, APPROVED = 2, FRAME = 3, RESULT = 4, PING = 5;
    static final int ACCEPTED = 1, BUSY = 2, CANCELED = 3, STALE_VIEW = 4, REJECTED = 5;
    static final int MAX_FRAME = 1024 * 1024;
    static final int MAX_POINTS = 160;
    static final int MAX_DURATION = 3000;
    static final String VERSION = "rca1";
    private static final int BASE64 = Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP;

    static String token() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return encode(bytes);
    }

    static String encode(byte[] bytes) {
        return Base64.encodeToString(bytes, BASE64);
    }

    static List<String> localAddresses() {
        ArrayList<String> addresses = new ArrayList<>();
        try {
            for (NetworkInterface adapter : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!adapter.isUp()) continue;
                for (InetAddress ip : Collections.list(adapter.getInetAddresses())) {
                    if (ip instanceof Inet4Address && isPrivate(ip)) {
                        addresses.add(ip.getHostAddress());
                    }
                }
            }
        } catch (IOException ignored) {
            // The loopback address also works through a local ADB test forward.
        }
        if (!addresses.contains("127.0.0.1")) addresses.add("127.0.0.1");
        addresses.sort((a, b) -> Integer.compare(addressPriority(b), addressPriority(a)));
        return addresses;
    }

    static boolean isPrivate(InetAddress ip) {
        byte[] bytes = ip.getAddress();
        return ip.isLoopbackAddress() || ip.isSiteLocalAddress()
                || (bytes.length == 4 && bytes[0] == 100 && (bytes[1] & 0xc0) == 64);
    }

    private static int addressPriority(String address) {
        if (address.startsWith("100.")) return 2;
        return address.startsWith("127.") ? 0 : 1;
    }

    static final class Invitation {
        final String host;
        final int port;
        final byte[] pin;
        final String secret;

        private Invitation(String host, int port, byte[] pin, String secret) {
            this.host = host;
            this.port = port;
            this.pin = pin;
            this.secret = secret;
        }

        static Invitation parse(String input) {
            String[] components = input.trim().split("/", -1);
            if (components.length != 5 || !VERSION.equals(components[0])
                    || !components[1].matches("[a-zA-Z0-9.-]{1,253}")
                    || !components[2].matches("[0-9]{1,5}")
                    || !components[3].matches("[a-zA-Z0-9_-]{43}")
                    || !components[4].matches("[a-zA-Z0-9_-]{32}")) {
                throw new IllegalArgumentException("请输入完整邀请");
            }
            int port = Integer.parseInt(components[2]);
            if (port < 1 || port > 65535) throw new IllegalArgumentException("邀请端口无效");
            return new Invitation(components[1], port, Base64.decode(components[3], BASE64), components[4]);
        }
    }

    static final class Frame {
        final int revision;
        final byte[] jpeg;
        Frame(int revision, byte[] jpeg) {
            this.revision = revision;
            this.jpeg = jpeg;
        }
    }

    static final class Touch {
        final int revision;
        final int millis;
        final float[] points;
        Touch(int revision, int millis, float[] points) {
            this.revision = revision;
            this.millis = millis;
            this.points = points;
        }

        static Touch read(DataInputStream input) throws IOException {
            int revision = input.readInt();
            int millis = input.readUnsignedShort();
            int count = input.readUnsignedShort();
            if (count < 1 || count > MAX_POINTS || millis < 45 || millis > MAX_DURATION) {
                throw new IOException("Invalid gesture size or duration");
            }
            float[] points = new float[count * 2];
            for (int i = 0; i < points.length; i++) {
                float point = input.readFloat();
                if (!Float.isFinite(point) || point < 0 || point > 1) throw new IOException("Invalid coordinate");
                points[i] = point;
            }
            return new Touch(revision, millis, points);
        }

        void write(DataOutputStream output) throws IOException {
            output.writeInt(revision);
            output.writeShort(millis);
            output.writeShort(points.length / 2);
            for (float point : points) output.writeFloat(point);
        }
    }
}
