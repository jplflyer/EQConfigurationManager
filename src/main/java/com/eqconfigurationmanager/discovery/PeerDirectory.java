package com.eqconfigurationmanager.discovery;

import java.net.Inet4Address;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.eqconfigurationmanager.discovery.PeerDiscovery.HttpStatus;
import com.eqconfigurationmanager.discovery.PeerDiscovery.Peer;

final class PeerDirectory {

    private static final int MAX_PEERS = 256;
    private static final long OFFLINE_AFTER = Duration.ofMinutes(2).toNanos();
    private static final long HTTP_RECHECK_INTERVAL = Duration.ofSeconds(30).toNanos();
    private final Map<UUID, Observation> peers = new LinkedHashMap<>();

    synchronized boolean observe(DiscoveryPacket packet, Inet4Address address, long now) {
        Observation previous = peers.get(packet.id());
        boolean newPresence = previous == null || !previous.online(now);
        if (previous == null && peers.size() >= MAX_PEERS) {
            var offline = peers.entrySet().stream().filter(entry -> !entry.getValue().online(now)).findFirst();
            if (offline.isEmpty()) {
                return false;
            }
            peers.remove(offline.get().getKey());
        }
        if (!newPresence && !previous.address().equals(address)) {
            return false;
        }
        HttpStatus http = newPresence ? HttpStatus.NOT_CHECKED : previous.http();
        long lastProbe = newPresence ? 0 : previous.lastProbe();
        peers.put(packet.id(), new Observation(packet.name(), address, http, now, lastProbe));
        return true;
    }

    synchronized boolean beginProbe(UUID id, Inet4Address address, long now) {
        Observation peer = peers.get(id);
        if (peer == null || !peer.address().equals(address) || peer.http() == HttpStatus.CHECKING) {
            return false;
        }
        if (peer.http() != HttpStatus.NOT_CHECKED && now - peer.lastProbe() < HTTP_RECHECK_INTERVAL) {
            return false;
        }
        peers.put(id, new Observation(peer.name(), peer.address(), HttpStatus.CHECKING, peer.lastSeen(), now));
        return true;
    }

    synchronized void finishProbe(UUID id, Inet4Address address, boolean reachable) {
        Observation peer = peers.get(id);
        if (peer != null && peer.address().equals(address) && peer.http() == HttpStatus.CHECKING) {
            peers.put(id, peer.withHttp(reachable ? HttpStatus.REACHABLE : HttpStatus.UNREACHABLE));
        }
    }

    synchronized List<Peer> snapshot(long now) {
        return peers.entrySet().stream()
                .map(entry -> {
                    Observation observation = entry.getValue();
                    return new Peer(entry.getKey(), observation.name(), observation.address().getHostAddress(),
                            observation.online(now), observation.http());
                })
                .sorted(Comparator.comparing(Peer::online).reversed()
                        .thenComparing(Peer::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Peer::address))
                .toList();
    }

    private record Observation(String name, Inet4Address address, HttpStatus http, long lastSeen, long lastProbe) {
        boolean online(long now) {
            return now - lastSeen < OFFLINE_AFTER;
        }

        Observation withHttp(HttpStatus updated) {
            return new Observation(name, address, updated, lastSeen, lastProbe);
        }
    }
}
