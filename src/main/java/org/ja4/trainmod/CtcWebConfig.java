package org.ja4.trainmod;

import com.electronwill.nightconfig.toml.TomlParser;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.jspecify.annotations.Nullable;

record CtcWebConfig(@Nullable Inet4Address address, int port) {
    static final int DEFAULT_PORT = 9343;
    static final String FILE_NAME = "trainmod-ctc.toml";
    static final Inet4Address LOOPBACK = (Inet4Address) InetAddress.ofLiteral("127.0.0.1");
    static final CtcWebConfig RANDOM_LOCAL = new CtcWebConfig(LOOPBACK, 0);

    static CtcWebConfig read(Path file, int initialPort) throws IOException {
        if (Files.notExists(file)) {
            Files.createDirectories(file.getParent());
            try {
                Files.writeString(file, """
                    # Use "lan", "localhost", or a private IPv4 address assigned to this host.
                    ip = "localhost"
                    # Comment out or remove the port line for a random five-digit localhost port.
                    port = %d
                    """.formatted(initialPort), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            } catch (FileAlreadyExistsException ignored) {
                // Another server in this installation created the file.
            }
        }
        try (var reader = Files.newBufferedReader(file)) {
            var config = new TomlParser().parse(reader);
            Object ip = config.getOrElse("ip", "localhost");
            Inet4Address address = parseAddress(ip);
            Object port = config.get("port");
            if (port == null) return RANDOM_LOCAL;
            if (!(port instanceof Integer || port instanceof Long)
                || ((Number) port).longValue() < 1 || ((Number) port).longValue() > 65_535) {
                throw new IllegalArgumentException("port must be an integer from 1 to 65535 or be omitted");
            }
            return new CtcWebConfig(address, ((Number) port).intValue());
        }
    }

    private static @Nullable Inet4Address parseAddress(Object value) {
        if (value instanceof String name) {
            if (name.equalsIgnoreCase("lan")) return null;
            if (name.equalsIgnoreCase("localhost")) return LOOPBACK;
            if (InetAddress.ofLiteral(name) instanceof Inet4Address ipv4 && isLocalAddress(ipv4)) return ipv4;
        }
        throw new IllegalArgumentException("ip must be lan, localhost, or a local IPv4 address");
    }

    static boolean isLocalAddress(InetAddress address) {
        return address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress();
    }

    Inet4Address loopback() { return address != null && address.isLoopbackAddress() ? address : LOOPBACK; }

    boolean allowsLan(InetAddress candidate) { return port != 0 && (address == null || address.equals(candidate)); }
}
