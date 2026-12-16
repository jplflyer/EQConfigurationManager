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
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import com.eqconfigurationmanager.storage.ApplicationDirectories;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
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
    private final ApplicationEventPublisher events;

    public EverQuestCatalog(ApplicationDirectories directories, JsonMapper json, ApplicationEventPublisher events) {
        this.directories = directories;
        this.json = json;
        this.events = events;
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
        return saveIfChanged(file, previous, previous.withInstallations(scanned));
    }

    public synchronized Catalog add(Path directory) throws IOException {
        Path file = catalogFile();
        Catalog previous = read(file);
        Installation added = scan(directory.toRealPath());

        List<Installation> updated = new ArrayList<>(previous.installations());
        for (int index = 0; index < updated.size(); index++) {
            if (Path.of(updated.get(index).directory()).equals(Path.of(added.directory()))) {
                updated.set(index, added);
                return saveIfChanged(file, previous, previous.withInstallations(updated));
            }
        }
        updated.add(added);
        return saveIfChanged(file, previous, previous.withInstallations(updated));
    }

    public synchronized Catalog setManagedServers(List<Server> servers) throws IOException {
        Path file = catalogFile();
        Catalog previous = read(file);
        Map<String, Server> updated = new TreeMap<>();
        previous.servers().forEach(server -> updated.put(server.name(), server));
        servers.forEach(server -> updated.put(server.name(), server));
        return saveIfChanged(file, previous, new Catalog(previous.installations(), List.copyOf(updated.values()),
                previous.machineName(), previous.characterSources(), previous.machineId()));
    }

    public synchronized Catalog setMachineName(String name) throws IOException {
        String machineName = Objects.requireNonNull(name).strip();
        if (machineName.isEmpty()) {
            throw new IllegalArgumentException("Enter a name for this machine.");
        }
        Path file = catalogFile();
        Catalog previous = read(file);
        Catalog updated = saveIfChanged(file, previous, new Catalog(previous.installations(), previous.servers(),
                machineName, previous.characterSources(), previous.machineId()));
        if (!updated.equals(previous)) {
            events.publishEvent(new MachineNameChanged(machineName));
        }
        return updated;
    }

    public synchronized LocalMachine localMachine() throws IOException {
        Path file = catalogFile();
        Catalog previous = read(file);
        if (previous.machineId() != null) {
            return new LocalMachine(previous.machineId(), previous.machineName());
        }
        UUID id = UUID.randomUUID();
        saveIfChanged(file, previous, new Catalog(previous.installations(), previous.servers(),
                previous.machineName(), previous.characterSources(), id));
        return new LocalMachine(id, previous.machineName());
    }

    public synchronized Catalog setCharacterSource(CharacterConfig character, MachineSource source) throws IOException {
        Path file = catalogFile();
        Catalog previous = read(file);
        List<CharacterSource> sources = new ArrayList<>(previous.characterSources());
        sources.removeIf(entry -> entry.matches(character));
        if (source != null) {
            sources.add(new CharacterSource(character.server(), character.name(), source));
        }
        return saveIfChanged(file, previous, new Catalog(previous.installations(), previous.servers(),
                previous.machineName(), sources, previous.machineId()));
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

    private Catalog saveIfChanged(Path file, Catalog previous, Catalog updated) throws IOException {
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

    public record Catalog(List<Installation> installations, List<Server> servers, String machineName,
            List<CharacterSource> characterSources, UUID machineId) {
        public Catalog {
            installations = List.copyOf(installations);
            servers = servers == null ? List.of() : List.copyOf(servers);
            characterSources = characterSources == null ? List.of() : List.copyOf(characterSources);
        }

        public Catalog(List<Installation> installations) {
            this(installations, List.of(), null, List.of(), null);
        }

        private Catalog withInstallations(List<Installation> scanned) {
            Map<String, Server> known = new TreeMap<>();
            servers.forEach(server -> known.put(server.name(), server));
            for (Installation installation : scanned) {
                for (CharacterConfig character : installation.characters()) {
                    known.putIfAbsent(character.server(), new Server(character.server(), true));
                }
            }
            return new Catalog(scanned, List.copyOf(known.values()), machineName, characterSources, machineId);
        }

        public List<CharacterConfig> managedCharacters(Installation installation) {
            return installation.characters().stream()
                    .filter(character -> servers.stream().noneMatch(
                            server -> !server.managed() && server.name().equals(character.server())))
                    .toList();
        }

        public MachineSource sourceFor(CharacterConfig character) {
            return characterSources.stream().filter(entry -> entry.matches(character))
                    .map(CharacterSource::source).findFirst().orElse(null);
        }

        public String sourceLabel(CharacterConfig character) {
            MachineSource source = sourceFor(character);
            if (source == null) {
                return "Unassigned";
            }
            if (source.local()) {
                return machineName == null ? "This machine" : machineName + " (this machine)";
            }
            return source.name();
        }
    }

    public record LocalMachine(UUID id, String name) {}

    public record MachineNameChanged(String name) {}

    public record Server(String name, boolean managed) {
        public Server {
            name = Objects.requireNonNull(name).toLowerCase(Locale.ROOT);
        }
    }

    public record CharacterSource(String server, String character, MachineSource source) {
        boolean matches(CharacterConfig config) {
            return server.equalsIgnoreCase(config.server()) && character.equalsIgnoreCase(config.name());
        }
    }

    public record MachineSource(boolean local, String name) {
        public MachineSource {
            if (local) {
                name = null;
            } else if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Enter a name for the source machine.");
            } else {
                name = name.strip();
            }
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
