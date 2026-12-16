package com.eqconfigurationmanager.everquest;

import java.util.Locale;
import java.util.Objects;

public record CharacterPersona(String name, String server, String classCode) {

    public CharacterPersona {
        if (!name.matches("[a-zA-Z][a-zA-Z0-9]*") || !server.matches("[a-zA-Z0-9-]+")
                || classCode != null && !classCode.matches("[a-zA-Z]{3}")) {
            throw new IllegalArgumentException("Invalid EverQuest character or persona");
        }
        server = server.toLowerCase(Locale.ROOT);
        classCode = classCode == null ? null : classCode.toUpperCase(Locale.ROOT);
    }

    boolean sameCharacter(CharacterPersona other) {
        return name.equalsIgnoreCase(other.name) && server.equals(other.server);
    }

    public boolean matches(CharacterPersona other) {
        return sameCharacter(other) && Objects.equals(classCode, other.classCode);
    }

    public String className() {
        if (classCode == null) {
            return "Legacy";
        }
        return switch (classCode) {
            case "BRD" -> "Bard";
            case "BST" -> "Beastlord";
            case "BER" -> "Berserker";
            case "CLR" -> "Cleric";
            case "DRU" -> "Druid";
            case "ENC" -> "Enchanter";
            case "MAG" -> "Magician";
            case "MNK" -> "Monk";
            case "NEC" -> "Necromancer";
            case "PAL" -> "Paladin";
            case "RNG" -> "Ranger";
            case "ROG" -> "Rogue";
            case "SHD" -> "Shadowknight";
            case "SHM" -> "Shaman";
            case "WAR" -> "Warrior";
            case "WIZ" -> "Wizard";
            default -> classCode;
        };
    }
}
