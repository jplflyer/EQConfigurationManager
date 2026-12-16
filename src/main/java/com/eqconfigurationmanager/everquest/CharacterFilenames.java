package com.eqconfigurationmanager.everquest;

import java.util.Locale;
import java.util.regex.Pattern;

final class CharacterFilenames {

    private static final String IDENTITY = "([a-z][a-z0-9]*)_([a-z0-9-]+)";
    private static final Pattern SETTINGS = Pattern.compile(
            "^(UI_)?" + IDENTITY + "(?:_(BRD|BST|BER|CLR|DRU|ENC|MAG|MNK|NEC|PAL|RNG|ROG|SHD|SHM|WAR|WIZ))?\\.ini$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LOOT = Pattern.compile(
            "^LF(?:_([a-z0-9-]+))?_" + IDENTITY + "\\.ini$", Pattern.CASE_INSENSITIVE);

    private CharacterFilenames() {}

    static SettingsFile settings(String filename) {
        var match = SETTINGS.matcher(filename);
        if (!match.matches()) {
            return null;
        }
        var persona = new CharacterPersona(match.group(2), match.group(3), match.group(4));
        return new SettingsFile(persona, match.group(1) != null, filename.substring(match.start(2), match.end() - 4));
    }

    static LootFile loot(String filename) {
        var match = LOOT.matcher(filename);
        if (!match.matches()) {
            return null;
        }
        String variant = match.group(1) == null ? "" : match.group(1);
        return new LootFile(new CharacterPersona(match.group(2), match.group(3), null), variant);
    }

    record SettingsFile(CharacterPersona persona, boolean ui, String stem) {}

    record LootFile(CharacterPersona persona, String variant) {
        String key() {
            return variant.toLowerCase(Locale.ROOT);
        }
    }
}
