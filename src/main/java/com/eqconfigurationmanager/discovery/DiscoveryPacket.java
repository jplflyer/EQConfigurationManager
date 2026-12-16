package com.eqconfigurationmanager.discovery;

import java.util.UUID;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

record DiscoveryPacket(String protocol, int version, Kind kind, UUID id, String name) {

    static final int MAX_BYTES = 1024;
    private static final String PROTOCOL = "eq-configuration-manager";
    private static final int VERSION = 1;
    private static final int MAX_NAME_LENGTH = 100;

    enum Kind { HELLO, ANNOUNCE }

    static DiscoveryPacket outgoing(Kind kind, UUID id, String name) {
        String sanitized = name.replaceAll("\\p{Cntrl}", " ").strip();
        if (sanitized.isBlank()) {
            sanitized = "Unnamed machine";
        }
        int end = sanitized.offsetByCodePoints(0, Math.min(
                sanitized.codePointCount(0, sanitized.length()), MAX_NAME_LENGTH));
        return new DiscoveryPacket(PROTOCOL, VERSION, kind, id, sanitized.substring(0, end));
    }

    static DiscoveryPacket decode(JsonMapper json, byte[] data, int length) {
        if (length == 0 || length > MAX_BYTES) {
            return null;
        }
        try {
            var packet = json.readValue(data, 0, length, DiscoveryPacket.class);
            if (packet == null || !PROTOCOL.equals(packet.protocol()) || packet.version() != VERSION
                    || packet.kind() == null || packet.id() == null || packet.name() == null || packet.name().isBlank()
                    || packet.name().codePointCount(0, packet.name().length()) > MAX_NAME_LENGTH
                    || packet.name().codePoints().anyMatch(Character::isISOControl)) {
                return null;
            }
            return packet;
        } catch (JacksonException e) {
            return null;
        }
    }
}
