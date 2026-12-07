package shared;

import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** LAN-only server discovery: the client broadcasts a UDP probe, the server answers with its TCP port. */
public final class Discovery {
    public static final int UDP_PORT = 45050; // 5050 is held by a Windows svchost service
    private static final String PROBE = "UNOPIXEL?";
    private static final String REPLY = "UNOPIXEL ";

    private Discovery() {}

    /** Answers probes forever on a daemon thread; silently does nothing if the UDP port is taken. */
    public static void serve(int tcpPort) {
        try {
            var socket = new DatagramSocket(UDP_PORT);
            var thread = new Thread(() -> {
                var buffer = new byte[64];
                while (!socket.isClosed()) {
                    try {
                        var packet = new DatagramPacket(buffer, buffer.length);
                        socket.receive(packet);
                        if (!new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8).equals(PROBE))
                            continue;
                        byte[] reply = (REPLY + tcpPort).getBytes(StandardCharsets.UTF_8);
                        socket.send(new DatagramPacket(reply, reply.length, packet.getSocketAddress()));
                    } catch (IOException ignored) {
                        // A bad probe must not stop discovery.
                    }
                }
            }, "uno-discovery");
            thread.setDaemon(true);
            thread.start();
        } catch (SocketException ex) {
            System.err.println("LAN discovery disabled: " + ex.getMessage());
        }
    }

    /** Networks that drop broadcasts (schools, cafes) often still pass unicast, so probe every host of small subnets. */
    private static void addSubnetHosts(java.util.Set<InetAddress> targets, InterfaceAddress address) {
        int prefix = address.getNetworkPrefixLength();
        if (!(address.getAddress() instanceof Inet4Address) || prefix < 22 || prefix > 30) return;
        int self = ByteBuffer.wrap(address.getAddress().getAddress()).getInt();
        int mask = -1 << (32 - prefix);
        try {
            for (int host = (self & mask) + 1; host < (self | ~mask); host++)
                if (host != self) targets.add(InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(host).array()));
        } catch (UnknownHostException ignored) {
            // A 4-byte address is always valid.
        }
    }

    /** Blocks up to timeoutMs; returns the first server's address and TCP port, if any answers. */
    public static Optional<InetSocketAddress> find(int timeoutMs) {
        try (var socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setSoTimeout(timeoutMs);
            byte[] probe = PROBE.getBytes(StandardCharsets.UTF_8);
            var targets = new java.util.LinkedHashSet<InetAddress>();
            targets.add(InetAddress.getByName("255.255.255.255"));
            // Limited broadcast is dropped on some adapters, so also hit each interface's own broadcast address.
            for (var nic : java.util.Collections.list(NetworkInterface.getNetworkInterfaces()))
                if (nic.isUp() && !nic.isLoopback())
                    for (var address : nic.getInterfaceAddresses())
                        if (address.getBroadcast() != null) {
                            targets.add(address.getBroadcast());
                            addSubnetHosts(targets, address);
                        }
            for (var target : targets) socket.send(new DatagramPacket(probe, probe.length, target, UDP_PORT));
            var buffer = new byte[64];
            var packet = new DatagramPacket(buffer, buffer.length);
            socket.receive(packet);
            String text = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
            if (!text.startsWith(REPLY)) return Optional.empty();
            int port = Integer.parseInt(text.substring(REPLY.length()).strip());
            return Optional.of(new InetSocketAddress(packet.getAddress(), port));
        } catch (IOException | RuntimeException ex) {
            return Optional.empty();
        }
    }
}
