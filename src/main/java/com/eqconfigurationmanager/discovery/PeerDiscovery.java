package com.eqconfigurationmanager.discovery;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import com.eqconfigurationmanager.discovery.DiscoveryPacket.Kind;
import com.eqconfigurationmanager.everquest.EverQuestCatalog;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.MachineNameChanged;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Service
public class PeerDiscovery {

    private static final int UDP_PORT = 18766;
    public static final int HTTP_PORT = 18765;
    private static final long ANNOUNCE_EVERY = Duration.ofSeconds(45).toNanos();
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(3);

    private final JsonMapper json;
    private final EverQuestCatalog catalog;
    private final HttpClient http;
    private final PeerDirectory peers = new PeerDirectory();
    private final Semaphore ongoingProbes = new Semaphore(8);
    private final boolean enabled;
    private volatile State state;
    private volatile String name;
    private DatagramSocket socket;

    public PeerDiscovery(JsonMapper json, EverQuestCatalog catalog, HttpClient http,
            @Value("${app.discovery.enabled:true}") boolean enabled) {
        this.json = json;
        this.catalog = catalog;
        this.http = http;
        this.enabled = enabled;
        state = enabled ? State.STARTING : State.DISABLED;
    }

    @EventListener(ApplicationReadyEvent.class)
    synchronized void start() {
        if (!enabled) {
            return;
        }
        try {
            var local = catalog.localMachine();
            name = local.name() == null ? MachineHostname.detect() : local.name();
            socket = new DatagramSocket(null);
            socket.setBroadcast(true);
            socket.setSoTimeout(1000);
            socket.bind(new InetSocketAddress(UDP_PORT));
            DatagramSocket listener = socket;
            state = State.LISTENING;
            Thread.ofVirtual().name("eqcm-peer-discovery").start(() -> listen(listener, local.id()));
            log.info("Peer discovery is listening on UDP port {}", UDP_PORT);
        } catch (IOException | JacksonException e) {
            shutdown();
            state = State.UNAVAILABLE;
            log.warn("Could not start LAN discovery", e);
        }
    }

    @EventListener
    void machineRenamed(MachineNameChanged event) {
        name = event.name();
    }

    @PreDestroy
    synchronized void shutdown() {
        if (socket != null) {
            socket.close();
        }
    }

    public State state() {
        return state;
    }

    public List<Peer> snapshot() {
        return peers.snapshot(System.nanoTime());
    }

    private void listen(DatagramSocket listener, UUID localId) {
        byte[] buffer = new byte[DiscoveryPacket.MAX_BYTES + 1];
        var incoming = new DatagramPacket(buffer, buffer.length);
        List<InterfaceAddress> interfaces = List.of();
        String lastName = null;
        long lastAnnouncement = System.nanoTime();
        try {
            while (!listener.isClosed()) {
                long now = System.nanoTime();
                String advertisedName = name;
                if (!advertisedName.equals(lastName) || now - lastAnnouncement >= ANNOUNCE_EVERY) {
                    interfaces = broadcastInterfaces();
                    var packet = DiscoveryPacket.outgoing(lastName == null ? Kind.HELLO : Kind.ANNOUNCE,
                            localId, advertisedName);
                    for (InterfaceAddress link : interfaces) {
                        send(listener, packet, new InetSocketAddress(link.getBroadcast(), UDP_PORT));
                    }
                    lastName = advertisedName;
                    lastAnnouncement = now;
                }
                try {
                    incoming.setLength(buffer.length);
                    listener.receive(incoming);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                if (!(incoming.getAddress() instanceof Inet4Address source)
                        || interfaces.stream().noneMatch(link -> onLink(link, source))) {
                    continue;
                }
                DiscoveryPacket received = DiscoveryPacket.decode(json, buffer, incoming.getLength());
                if (received == null || localId.equals(received.id())
                        || !peers.observe(received, source, System.nanoTime())) {
                    continue;
                }
                if (received.kind() == Kind.HELLO) {
                    send(listener, DiscoveryPacket.outgoing(Kind.ANNOUNCE, localId, advertisedName),
                            new InetSocketAddress(source, incoming.getPort()));
                }
                probe(received.id(), source);
            }
        } catch (IOException e) {
            if (!listener.isClosed()) {
                state = State.UNAVAILABLE;
                log.warn("LAN discovery stopped", e);
            }
        } finally {
            listener.close();
        }
    }

    private List<InterfaceAddress> broadcastInterfaces() {
        var addresses = new ArrayList<InterfaceAddress>();
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (network.isUp() && !network.isLoopback()) {
                    network.getInterfaceAddresses().stream()
                            .filter(address -> address.getBroadcast() != null)
                            .forEach(addresses::add);
                }
            }
        } catch (SocketException e) {
            log.debug("Could not list LAN interfaces for peer discovery", e);
        }
        return addresses;
    }

    static boolean onLink(InterfaceAddress local, Inet4Address source) {
        if (!(local.getAddress() instanceof Inet4Address address) || source.isAnyLocalAddress()
                || source.isLoopbackAddress() || source.isMulticastAddress() || source.equals(local.getBroadcast())) {
            return false;
        }
        int prefix = local.getNetworkPrefixLength();
        if (prefix < 1 || prefix > 32) {
            return false;
        }
        int mask = -1 << (32 - prefix);
        return (ipv4Bits(address) & mask) == (ipv4Bits(source) & mask);
    }

    private static int ipv4Bits(Inet4Address address) {
        byte[] octets = address.getAddress();
        return (Byte.toUnsignedInt(octets[0]) << 24) | (Byte.toUnsignedInt(octets[1]) << 16)
                | (Byte.toUnsignedInt(octets[2]) << 8) | Byte.toUnsignedInt(octets[3]);
    }

    private void send(DatagramSocket listener, DiscoveryPacket packet, InetSocketAddress destination) {
        byte[] payload = json.writeValueAsBytes(packet);
        try {
            listener.send(new DatagramPacket(payload, payload.length, destination));
        } catch (IOException e) {
            log.debug("Could not send LAN discovery packet to {}", destination, e);
        }
    }

    private void probe(UUID id, Inet4Address address) {
        if (!ongoingProbes.tryAcquire()) {
            return;
        }
        if (!peers.beginProbe(id, address, System.nanoTime())) {
            ongoingProbes.release();
            return;
        }
        // Use the on-link sender and the app's fixed endpoint. Advertisements do not supply URLs.
        var endpoint = URI.create("http://" + address.getHostAddress() + ":" + HTTP_PORT + "/api/identity");
        var request = HttpRequest.newBuilder(endpoint).timeout(HTTP_TIMEOUT)
                .method("HEAD", HttpRequest.BodyPublishers.noBody()).build();
        http.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .whenComplete((response, failure) -> {
                    peers.finishProbe(id, address, failure == null && response.statusCode() == 200);
                    ongoingProbes.release();
                    if (failure != null) {
                        log.debug("HTTP identity check failed for {}", endpoint, failure);
                    } else if (response.statusCode() != 200) {
                        log.debug("HTTP identity check for {} returned {}", endpoint, response.statusCode());
                    }
                });
    }

    public enum State { DISABLED, STARTING, LISTENING, UNAVAILABLE }

    public enum HttpStatus { NOT_CHECKED, CHECKING, REACHABLE, UNREACHABLE }

    public record Peer(UUID id, String name, String address, boolean online, HttpStatus httpStatus) {}
}
