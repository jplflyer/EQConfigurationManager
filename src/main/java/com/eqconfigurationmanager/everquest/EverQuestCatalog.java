package com.eqconfigurationmanager.everquest;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import com.eqconfigurationmanager.storage.ApplicationDirectories;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Service
public class EverQuestCatalog {

    private static final Pattern CHARACTER_FILE = Pattern.compile(
            "^(?:UI_)?([a-z][a-z0-9]*)_([a-z0-9-]+)"
                    + "(?:_(?:BRD|BST|BER|CLR|DRU|ENC|MAG|MNK|NEC|PAL|RNG|ROG|SHD|SHM|WAR|WIZ))?\\.ini$",
            Pattern.CASE_INSENSITIVE);
    private final ApplicationDirectories directories;
    private final JsonMapper json;

    public EverQuestCatalog(ApplicationDirectories directories, JsonMapper json) {
        this.directories = directories;
        this.json = json;
    }

    public synchronized Catalog refresh() throws IOException {
        Path file = catalogFile();
        Catalog previous = read(file);
        Map<Path, Installation> installations = new LinkedHashMap<>();
        for (Installation installation : previous.installations()) {
            installations.put(Path.of(installation.directory()), installation);
        }

        Path defaultDirectory = defaultDirectory();
        if (defaultDirectory != null && Files.isDirectory(defaultDirectory)) {
            Path path = defaultDirectory.toRealPath();
            installations.putIfAbsent(path, new Installation(path.toString(), List.of(), false));
        }

        List<Installation> scanned = new ArrayList<>();
        for (var entry : installations.entrySet()) {
            try {
                scanned.add(scan(entry.getKey()));
            } catch (IOException e) {
                log.warn("Could not scan EverQuest folder {}: {}", entry.getKey(), e.getMessage());
                scanned.add(new Installation(entry.getValue().directory(), entry.getValue().characters(), false));
            }
        }
        return saveIfChanged(file, previous, scanned);
    }

    public synchronized Catalog add(Path directory) throws IOException {
        Path file = catalogFile();
        Catalog previous = read(file);
        Installation added = scan(directory.toRealPath());

        List<Installation> updated = new ArrayList<>(previous.installations());
        for (int index = 0; index < updated.size(); index++) {
            if (Path.of(updated.get(index).directory()).equals(Path.of(added.directory()))) {
                updated.set(index, added);
                return saveIfChanged(file, previous, updated);
            }
        }
        updated.add(added);
        return saveIfChanged(file, previous, updated);
    }

    private Path defaultDirectory() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            String publicDirectory = System.getenv("PUBLIC");
            Path base = publicDirectory == null || publicDirectory.isBlank()
                    ? Path.of(System.getenv().getOrDefault("SystemDrive", "C:") + "\\Users\\Public")
                    : Path.of(publicDirectory);
            return base.resolve(Path.of("Daybreak Game Company", "Installed Games", "EverQuest"));
        }
        if (os.startsWith("mac")) {
            return directories.macTestInstallation();
        }
        return null;
    }

    private Installation scan(Path directory) throws IOException {
        List<String> filenames = new ArrayList<>();
        try (var entries = Files.newDirectoryStream(directory)) {
            for (Path entry : entries) {
                if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    filenames.add(entry.getFileName().toString());
                }
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }

        filenames.sort(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()));
        Map<CharacterKey, List<String>> characters = new TreeMap<>(Comparator.comparing(CharacterKey::server)
                .thenComparing(CharacterKey::name, String.CASE_INSENSITIVE_ORDER));
        for (String filename : filenames) {
            var match = CHARACTER_FILE.matcher(filename);
            if (match.matches()) {
                var key = new CharacterKey(match.group(2).toLowerCase(Locale.ROOT), match.group(1));
                characters.computeIfAbsent(key, ignored -> new ArrayList<>()).add(filename);
            }
        }

        List<CharacterConfig> sorted = characters.entrySet().stream()
                .map(entry -> new CharacterConfig(entry.getKey().server(), entry.getKey().name(), entry.getValue()))
                .toList();
        return new Installation(directory.toString(), sorted, true);
    }

    private Path catalogFile() throws IOException {
        return directories.getOrCreate().resolve("installations.json");
    }

    private Catalog read(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            Catalog catalog = json.readValue(input, Catalog.class);
            if (catalog == null) {
                throw new IOException("Expected an EverQuest catalog in " + file);
            }
            return catalog;
        } catch (NoSuchFileException e) {
            return new Catalog(List.of());
        }
    }

    private Catalog saveIfChanged(Path file, Catalog previous, List<Installation> installations) throws IOException {
        Catalog updated = new Catalog(installations);
        if (!updated.equals(previous)) {
            Path temporary = Files.createTempFile(file.getParent(), "installations-", ".tmp");
            try {
                json.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), updated);
                try {
                    Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        return updated;
    }

    public record Catalog(List<Installation> installations) {
        public Catalog {
            installations = List.copyOf(installations);
        }
    }

    public record Installation(String directory, List<CharacterConfig> characters, boolean available) {
        public Installation {
            characters = List.copyOf(characters);
        }

        @Override
        public String toString() {
            return directory;
        }
    }

    public record CharacterConfig(String server, String name, List<String> files) {
        public CharacterConfig {
            files = List.copyOf(files);
        }
    }

    private record CharacterKey(String server, String name) {}
}
