package org.ja4.trainmod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CtcWebConfigTest {
    @Test
    void newConfigCopiesTheInitialPortAndAnOmittedPortStaysOmitted(@TempDir Path directory) throws IOException {
        var file = directory.resolve(CtcWebConfig.FILE_NAME);
        var initial = CtcWebConfig.read(file, 23_656);
        assertEquals(23_656, initial.port());
        assertEquals(CtcWebConfig.LOOPBACK, initial.address());
        assertFalse(initial.allowsLan(InetAddress.ofLiteral("192.168.2.40")));
        assertTrue(Files.readString(file).contains("ip = \"localhost\""));

        String omitted = Files.readString(file).replace("port = 23656", "# port = 23656");
        Files.writeString(file, omitted);
        var random = CtcWebConfig.read(file, CtcWebConfig.DEFAULT_PORT);
        assertEquals(CtcWebConfig.RANDOM_LOCAL, random);
        assertFalse(random.allowsLan(InetAddress.ofLiteral("192.168.2.40")));
        assertEquals(omitted, Files.readString(file));
    }

    @Test
    void aFixedPortUsesTheConfiguredInterface(@TempDir Path directory) throws IOException {
        var file = directory.resolve(CtcWebConfig.FILE_NAME);
        Files.writeString(file, "ip = \"192.168.2.40\"\nport = 8080\n");
        var config = CtcWebConfig.read(file, CtcWebConfig.DEFAULT_PORT);
        assertEquals(8080, config.port());
        assertTrue(config.allowsLan(InetAddress.ofLiteral("192.168.2.40")));
        assertFalse(config.allowsLan(InetAddress.ofLiteral("192.168.2.41")));

        Files.writeString(file, "ip = \"localhost\"\nport = 9343\n");
        var local = CtcWebConfig.read(file, CtcWebConfig.DEFAULT_PORT);
        assertEquals(CtcWebConfig.LOOPBACK, local.loopback());
        assertFalse(local.allowsLan(InetAddress.ofLiteral("192.168.2.40")));

        Files.writeString(file, "port = 9343\n");
        assertEquals(local, CtcWebConfig.read(file, CtcWebConfig.DEFAULT_PORT));

        Files.writeString(file, "ip = \"lan\"\nport = 9343\n");
        assertTrue(CtcWebConfig.read(file, CtcWebConfig.DEFAULT_PORT)
            .allowsLan(InetAddress.ofLiteral("192.168.2.40")));

        Files.writeString(file, "ip = \"0.0.0.0\"\nport = 9343\n");
        assertThrows(IllegalArgumentException.class, () -> CtcWebConfig.read(file, CtcWebConfig.DEFAULT_PORT));
    }
}
