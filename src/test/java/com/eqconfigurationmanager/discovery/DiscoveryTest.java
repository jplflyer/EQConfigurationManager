package com.eqconfigurationmanager.discovery;

import java.net.Inet4Address;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static com.eqconfigurationmanager.discovery.DiscoveryPacket.Kind.ANNOUNCE;
import static com.eqconfigurationmanager.discovery.DiscoveryPacket.Kind.HELLO;
import static com.eqconfigurationmanager.discovery.PeerDiscovery.HttpStatus.REACHABLE;
import static com.eqconfigurationmanager.discovery.PeerDiscovery.HttpStatus.UNREACHABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiscoveryTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void decodesOnlyValidDiscoveryPacketsWithinTheSizeLimit() {
        var hello = DiscoveryPacket.outgoing(HELLO, UUID.randomUUID(), "Desk PC");
        byte[] encoded = json.writeValueAsBytes(hello);
        assertEquals(hello, DiscoveryPacket.decode(json, encoded, encoded.length));

        var wrongVersion = new DiscoveryPacket(hello.protocol(), hello.version() + 1, HELLO, hello.id(), hello.name());
        byte[] unexpected = json.writeValueAsBytes(wrongVersion);
        assertNull(DiscoveryPacket.decode(json, unexpected, unexpected.length));
        assertNull(DiscoveryPacket.decode(json, new byte[]{'{', 'x'}, 2));
        byte[] oversized = new byte[DiscoveryPacket.MAX_BYTES + 1];
        assertNull(DiscoveryPacket.decode(json, oversized, oversized.length));
    }

    @Test
    void tracksNameChangesByIdAndMarksPeersOfflineAfterTwoMinutes() throws Exception {
        var peers = new PeerDirectory();
        UUID id = UUID.randomUUID();
        var firstAddress = (Inet4Address) Inet4Address.getByAddress(new byte[]{(byte) 192, (byte) 168, 1, 42});
        var secondAddress = (Inet4Address) Inet4Address.getByAddress(new byte[]{(byte) 192, (byte) 168, 1, 43});
        assertTrue(peers.observe(DiscoveryPacket.outgoing(HELLO, id, "Desk PC"), firstAddress, 0));
        assertTrue(peers.beginProbe(id, firstAddress, 0));
        peers.finishProbe(id, firstAddress, true);
        assertFalse(peers.beginProbe(id, firstAddress, 0));
        assertEquals(REACHABLE, peers.snapshot(0).getFirst().httpStatus());

        long heartbeat = Duration.ofSeconds(45).toNanos();
        var renamed = DiscoveryPacket.outgoing(ANNOUNCE, id, "Game Room");
        assertTrue(peers.observe(renamed, firstAddress, heartbeat));
        assertFalse(peers.observe(renamed, secondAddress, heartbeat));
        assertEquals("Game Room", peers.snapshot(heartbeat).getFirst().name());
        long deadline = heartbeat + Duration.ofMinutes(2).toNanos();
        assertTrue(peers.snapshot(deadline - 1).getFirst().online());
        assertFalse(peers.snapshot(deadline).getFirst().online());

        assertTrue(peers.observe(renamed, secondAddress, deadline));
        assertTrue(peers.beginProbe(id, secondAddress, deadline));
        var returned = peers.snapshot(deadline).getFirst();
        assertTrue(returned.online());
        assertEquals(secondAddress.getHostAddress(), returned.address());
        assertEquals(1, peers.snapshot(deadline).size());
    }

    @Test
    void rechecksHttpOnLaterAnnouncementsWithoutChangingUdpPresence() throws Exception {
        var peers = new PeerDirectory();
        UUID id = UUID.randomUUID();
        var address = (Inet4Address) Inet4Address.getByAddress(new byte[]{(byte) 192, (byte) 168, 1, 42});
        var announcement = DiscoveryPacket.outgoing(ANNOUNCE, id, "Game PC");
        assertTrue(peers.observe(announcement, address, 0));
        assertTrue(peers.beginProbe(id, address, 0));
        assertFalse(peers.beginProbe(id, address, 0));
        peers.finishProbe(id, address, false);
        assertEquals(UNREACHABLE, peers.snapshot(0).getFirst().httpStatus());

        long heartbeat = Duration.ofSeconds(45).toNanos();
        assertFalse(peers.beginProbe(id, address, Duration.ofSeconds(1).toNanos()));
        assertTrue(peers.observe(announcement, address, heartbeat));
        assertTrue(peers.beginProbe(id, address, heartbeat));
        peers.finishProbe(id, address, true);
        assertEquals(REACHABLE, peers.snapshot(heartbeat).getFirst().httpStatus());

        assertTrue(peers.observe(announcement, address, 2 * heartbeat));
        assertTrue(peers.beginProbe(id, address, 2 * heartbeat));
        peers.finishProbe(id, address, false);
        var peer = peers.snapshot(2 * heartbeat).getFirst();
        assertTrue(peer.online());
        assertEquals(UNREACHABLE, peer.httpStatus());
    }
}
