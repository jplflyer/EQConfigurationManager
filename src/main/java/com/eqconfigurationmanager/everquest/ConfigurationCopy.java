package com.eqconfigurationmanager.everquest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.eqconfigurationmanager.everquest.EverQuestCatalog.Catalog;
import com.eqconfigurationmanager.storage.ApplicationDirectories;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class ConfigurationCopy {

    private static final int MAX_TRANSFER_BYTES = 16 * 1024 * 1024;
    private static final int MAX_TRANSFER_FILES = 128;
    private final EverQuestCatalog catalog;
    private final ApplicationDirectories directories;

    public ConfigurationCopy(EverQuestCatalog catalog, ApplicationDirectories directories) {
        this.catalog = catalog;
        this.directories = directories;
    }

    public static List<Choice> choices(Catalog inventory) {
        return choices(inventory, false);
    }

    public static List<Choice> choices(Catalog inventory, boolean includeUnavailable) {
        var choices = new ArrayList<Choice>();
        for (var installation : inventory.installations()) {
            if (!installation.available() && !includeUnavailable) {
                continue;
            }
            for (var character : inventory.managedCharacters(installation)) {
                var personas = new LinkedHashMap<String, CharacterPersona>();
                for (String filename : character.files()) {
                    var file = CharacterFilenames.settings(filename);
                    if (file != null) {
                        personas.putIfAbsent(file.persona().classCode(), file.persona());
                    }
                }
                for (CharacterPersona persona : personas.values()) {
                    choices.add(new Choice(installation.directory(), persona));
                }
            }
        }
        choices.sort(Comparator.comparing((Choice choice) -> choice.persona().name(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(choice -> choice.persona().server())
                .thenComparing(choice -> choice.persona().className())
                .thenComparing(Choice::directory));
        return List.copyOf(choices);
    }

    public synchronized Result copy(Choice source, Choice destination, Set<Category> categories) throws IOException {
        return copy(source, destination, categories, null);
    }

    public synchronized Result copy(Choice source, Choice destination, Set<Category> categories, Preview expected)
            throws IOException {
        Plan plan = localPlan(source, destination, categories);
        checkPreview(plan, expected);
        return apply(plan);
    }

    public Preview preview(Choice source, Choice destination, Set<Category> categories) throws IOException {
        return localPlan(source, destination, categories).preview();
    }

    public Preview previewFromPeer(List<FileDescription> descriptions, Choice destination, Set<Category> categories)
            throws IOException {
        if (descriptions.size() > MAX_TRANSFER_FILES) {
            throw new IOException("The source has too many selected configuration files.");
        }
        var to = filesFor(catalog.refresh(), destination, categories.contains(Category.LOOT));
        var sources = descriptions.stream().map(description -> new SourceFile(null, description)).toList();
        return plan(sources, to, destination.persona(), categories).preview();
    }

    private Plan localPlan(Choice source, Choice destination, Set<Category> categories) throws IOException {
        Catalog inventory = catalog.refresh();
        var from = filesFor(inventory, source, categories.contains(Category.LOOT));
        var to = filesFor(inventory, destination, categories.contains(Category.LOOT));
        return plan(sourceFiles(from, categories), to, destination.persona(), categories);
    }

    public List<ExportChoice> exportChoices() throws IOException {
        return choices(catalog.refresh()).stream().map(choice -> {
            Path folder = Path.of(choice.directory()).getFileName();
            return new ExportChoice(exportId(choice), choice.persona(), folder == null ? "EverQuest" : folder.toString());
        }).toList();
    }

    public List<FileDescription> exportPreview(ExportRequest request) throws IOException {
        return exportSources(request).stream().map(SourceFile::description).toList();
    }

    public synchronized ExportBundle export(ExportRequest request) throws IOException {
        var files = new ArrayList<ExportFile>();
        int bytesLeft = MAX_TRANSFER_BYTES;
        for (SourceFile source : exportSources(request)) {
            try (var input = Files.newInputStream(source.path(), LinkOption.NOFOLLOW_LINKS)) {
                byte[] content = input.readNBytes(bytesLeft + 1);
                if (content.length > bytesLeft) {
                    throw new IOException("The selected character configuration is too large to transfer.");
                }
                var description = source.description();
                if (!description.stamp().digest().equals(digest(content))) {
                    throw new IOException("A source file changed during download. Preview the copy again.");
                }
                files.add(new ExportFile(description.category(), description.variant(), content, description));
                bytesLeft -= content.length;
            }
        }
        return new ExportBundle(files);
    }

    private List<SourceFile> exportSources(ExportRequest request) throws IOException {
        Catalog inventory = catalog.refresh();
        Choice choice = choices(inventory).stream().filter(entry -> exportId(entry).equals(request.choiceId()))
                .findFirst().orElseThrow(() -> new IOException("The source character or persona is unavailable."));
        var from = filesFor(inventory, choice, request.categories().contains(Category.LOOT));
        var sources = sourceFiles(from, request.categories());
        if (sources.size() > MAX_TRANSFER_FILES) {
            throw new IOException("The source has too many selected configuration files.");
        }
        return sources;
    }

    public synchronized Result copyFromPeer(ExportBundle bundle, Choice destination, Set<Category> categories)
            throws IOException {
        return copyFromPeer(bundle, destination, categories, null);
    }

    public synchronized Result copyFromPeer(ExportBundle bundle, Choice destination, Set<Category> categories,
            Preview expected) throws IOException {
        var to = filesFor(catalog.refresh(), destination, categories.contains(Category.LOOT));
        if (bundle.files().size() > MAX_TRANSFER_FILES) {
            throw new IOException("The source sent too many configuration files.");
        }
        Path staging = Files.createTempDirectory(directories.getOrCreate(), ".copy-download-");
        var sources = new ArrayList<SourceFile>();
        var temporary = new ArrayList<Path>();
        int bytesLeft = MAX_TRANSFER_BYTES;
        try {
            for (ExportFile file : bundle.files()) {
                bytesLeft -= file.contents().length;
                if (bytesLeft < 0) {
                    throw new IOException("The source sent too much configuration data.");
                }
                Path path = Files.createTempFile(staging, "config-", ".ini");
                temporary.add(path);
                Files.write(path, file.contents());
                var description = file.description() == null
                        ? describe(staging, file.category(), file.variant(), path) : file.description();
                if (description.category() != file.category() || !description.variant().equals(file.variant())
                        || !description.stamp().digest().equals(digest(file.contents()))) {
                    throw new IOException("The source sent a file that did not match its description.");
                }
                sources.add(new SourceFile(path, description));
            }
            Plan plan = plan(sources, to, destination.persona(), categories);
            checkPreview(plan, expected);
            return apply(plan);
        } finally {
            temporary.forEach(ConfigurationCopy::deleteTemporary);
            deleteTemporary(staging);
        }
    }

    private static String exportId(Choice choice) {
        var persona = choice.persona();
        String key = choice.directory() + '\n' + persona.server() + '\n' + persona.name().toLowerCase(Locale.ROOT)
                + '\n' + persona.classCode();
        return digest(key.getBytes(StandardCharsets.UTF_8));
    }

    private static List<SourceFile> sourceFiles(PersonaFiles files, Set<Category> categories) throws IOException {
        var sources = new ArrayList<SourceFile>();
        if (categories.contains(Category.UI) && files.ui() != null) {
            sources.add(new SourceFile(files.ui(), describe(files.root(), Category.UI, "", files.ui())));
        }
        if (categories.contains(Category.HOTKEYS) && files.hotkeys() != null) {
            sources.add(new SourceFile(files.hotkeys(), describe(files.root(), Category.HOTKEYS, "", files.hotkeys())));
        }
        if (categories.contains(Category.LOOT)) {
            for (LootEntry entry : files.loot().values()) {
                sources.add(new SourceFile(entry.path(), describe(files.root(), Category.LOOT, entry.variant(), entry.path())));
            }
        }
        return sources.stream().sorted(Comparator.comparing((SourceFile file) -> file.description().category())
                .thenComparing(file -> file.description().variant(), String.CASE_INSENSITIVE_ORDER)).toList();
    }

    private static FileDescription describe(Path root, Category category, String variant, Path path) throws IOException {
        return new FileDescription(category, variant, relativeName(root, path), stamp(path));
    }

    private static String relativeName(Path root, Path path) {
        return root.relativize(path).toString().replace(path.getFileSystem().getSeparator(), "/");
    }

    private static FileStamp stamp(Path path) throws IOException {
        requireRegularFile(path);
        long lastModified = Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis();
        MessageDigest digest = sha256();
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        if (Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis() != lastModified) {
            throw new IOException("A configuration file changed while it was being read. Preview the copy again.");
        }
        return new FileStamp(lastModified, HexFormat.of().formatHex(digest.digest()));
    }

    private static String digest(byte[] content) {
        return HexFormat.of().formatHex(sha256().digest(content));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Plan plan(List<SourceFile> sources, PersonaFiles to, CharacterPersona target, Set<Category> categories)
            throws IOException {
        if (categories.isEmpty()) {
            throw new IOException("Select at least one category to copy.");
        }
        var missing = EnumSet.copyOf(categories);
        var targets = new HashSet<Path>();
        var changes = new ArrayList<PlannedFile>();
        int unchanged = 0;
        for (SourceFile source : sources) {
            FileDescription file = source.description();
            if (!categories.contains(file.category()) || !file.variant().matches("[a-zA-Z0-9-]{0,32}")
                    || file.category() != Category.LOOT && !file.variant().isEmpty()) {
                throw new IOException("The source sent an unexpected configuration file.");
            }
            Path targetPath = destinationPath(to, target, file);
            if (!targets.add(targetPath)) {
                throw new IOException("More than one source file matches " + targetPath.getFileName() + ".");
            }
            missing.remove(file.category());
            FileStamp previous = Files.notExists(targetPath, LinkOption.NOFOLLOW_LINKS) ? null : stamp(targetPath);
            if (previous != null && previous.digest().equals(file.stamp().digest())) {
                unchanged++;
            } else {
                changes.add(new PlannedFile(targetPath, source.path(),
                        new PreviewFile(file, relativeName(to.root(), targetPath), previous)));
            }
        }
        return new Plan(to.root(), List.copyOf(changes), List.copyOf(missing), unchanged);
    }

    private static Path destinationPath(PersonaFiles to, CharacterPersona persona, FileDescription source) {
        return switch (source.category()) {
            case UI -> to.ui() == null ? to.root().resolve("UI_" + to.stem() + ".ini") : to.ui();
            case HOTKEYS -> to.hotkeys() == null ? to.root().resolve(to.stem() + ".ini") : to.hotkeys();
            case LOOT -> {
                LootEntry existing = to.loot().get(source.variant().toLowerCase(Locale.ROOT));
                String prefix = source.variant().isEmpty() ? "LF_" : "LF_" + source.variant() + "_";
                String filename = prefix + persona.name() + "_" + persona.server() + ".ini";
                yield existing == null ? to.root().resolve("userdata").resolve(filename) : existing.path();
            }
        };
    }

    private static void checkPreview(Plan plan, Preview expected) throws IOException {
        if (expected != null && !plan.preview().equals(expected)) {
            throw new IOException("The files changed after the preview. Open Copy again to review the changes.");
        }
    }

    private PersonaFiles filesFor(Catalog inventory, Choice choice, boolean includeLoot) throws IOException {
        var installation = inventory.installations().stream()
                .filter(entry -> entry.available() && entry.directory().equals(choice.directory()))
                .findFirst().orElseThrow(() -> new IOException("The selected EverQuest installation is unavailable."));
        var character = inventory.managedCharacters(installation).stream()
                .filter(entry -> choice.persona().name().equalsIgnoreCase(entry.name())
                        && choice.persona().server().equals(entry.server()))
                .findFirst();
        Path root = Path.of(installation.directory());
        if (!root.equals(root.toRealPath())) {
            throw new IOException("The selected EverQuest folder changed. Refresh and try again.");
        }
        Path ui = null;
        Path hotkeys = null;
        String stem = null;
        List<String> filenames = character.map(EverQuestCatalog.CharacterConfig::files).orElseGet(List::of);
        for (String filename : filenames) {
            var file = CharacterFilenames.settings(filename);
            if (file == null || !file.persona().matches(choice.persona())) {
                continue;
            }
            Path path = root.resolve(filename);
            if (file.ui()) {
                ui = unique(ui, path);
            } else {
                hotkeys = unique(hotkeys, path);
            }
            stem = file.stem();
        }
        if (stem == null) {
            if (!choice.createIfMissing() || !inventory.isManaged(choice.persona().server())) {
                throw new IOException("The selected persona is unavailable.");
            }
            var persona = choice.persona();
            stem = persona.name() + "_" + persona.server()
                    + (persona.classCode() == null ? "" : "_" + persona.classCode());
            var candidate = CharacterFilenames.settings(stem + ".ini");
            if (candidate == null || !candidate.persona().matches(persona)) {
                throw new IOException("This persona cannot be created from its source filename.");
            }
        }
        Path userdata = root.resolve("userdata");
        var loot = includeLoot ? lootFiles(userdata, choice.persona()) : Map.<String, LootEntry>of();
        return new PersonaFiles(root, stem, ui, hotkeys, loot);
    }

    private Map<String, LootEntry> lootFiles(Path directory, CharacterPersona persona) throws IOException {
        Map<String, LootEntry> results = new LinkedHashMap<>();
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) {
            return results;
        }
        requireLocalDirectory(directory);
        try (var entries = Files.newDirectoryStream(directory)) {
            for (Path path : entries) {
                var loot = CharacterFilenames.loot(path.getFileName().toString());
                if (loot == null || !loot.persona().sameCharacter(persona)) {
                    continue;
                }
                LootEntry previous = results.putIfAbsent(loot.key(), new LootEntry(path, loot.variant()));
                if (previous != null) {
                    unique(previous.path(), path);
                }
            }
        }
        return results;
    }

    private static Path unique(Path previous, Path path) throws IOException {
        if (previous != null) {
            throw new IOException("More than one file matches " + path.getFileName() + ".");
        }
        return path;
    }

    private Result apply(Plan plan) throws IOException {
        List<StagedFile> staged = new ArrayList<>();
        Path backupDirectory = null;
        try {
            for (PlannedFile file : plan.changes()) {
                Path destination = file.destination();
                Path source = file.source();
                requireRegularFile(source);
                FileStamp previous = file.preview().destinationStamp();

                Path parent = destination.getParent();
                Files.createDirectories(parent);
                requireLocalDirectory(parent);
                Path temporary = Files.createTempFile(parent, ".eqcm-copy-", ".tmp");
                try {
                    copyRegularFile(source, temporary);
                    if (!stamp(temporary).digest().equals(file.preview().source().stamp().digest())) {
                        throw new IOException("A source file changed during the copy. Preview the copy again.");
                    }
                    Path backup = null;
                    if (previous != null) {
                        if (!previous.equals(stamp(destination))) {
                            throw new IOException("A destination file changed during the copy. Preview the copy again.");
                        }
                        if (backupDirectory == null) {
                            Path backups = Files.createDirectories(directories.getOrCreate().resolve("copy-backups"));
                            backupDirectory = Files.createTempDirectory(backups, "copy-");
                        }
                        backup = backupDirectory.resolve(plan.root().relativize(destination));
                        Files.createDirectories(backup.getParent());
                        copyRegularFile(destination, backup);
                        if (!previous.digest().equals(stamp(backup).digest())) {
                            throw new IOException("A destination file changed while it was being backed up.");
                        }
                    }
                    staged.add(new StagedFile(destination, temporary, backup));
                } catch (IOException e) {
                    deleteTemporary(temporary);
                    throw e;
                }
            }
            install(staged);
            return new Result(staged.size(), backupDirectory, plan.missing());
        } finally {
            staged.forEach(file -> deleteTemporary(file.temporary()));
        }
    }

    private void install(List<StagedFile> staged) throws IOException {
        List<StagedFile> installed = new ArrayList<>();
        try {
            for (StagedFile file : staged) {
                if (file.backup() == null) {
                    Files.move(file.temporary(), file.destination());
                } else {
                    requireRegularFile(file.destination());
                    if (Files.mismatch(file.destination(), file.backup()) != -1) {
                        throw new IOException("A destination file changed during the copy. Exit EverQuest and try again.");
                    }
                    replace(file.temporary(), file.destination());
                }
                installed.add(file);
            }
        } catch (IOException failure) {
            for (StagedFile file : installed.reversed()) {
                try {
                    restore(file);
                } catch (IOException e) {
                    failure.addSuppressed(e);
                }
            }
            if (failure.getSuppressed().length > 0) {
                Path backup = installed.stream().map(StagedFile::backup).filter(Objects::nonNull)
                        .findFirst().orElse(null);
                throw new IOException("Could not restore every file after the failed copy."
                        + (backup == null ? "" : " A backup is available at " + backup.getParent()), failure);
            }
            throw failure;
        }
    }

    private void restore(StagedFile file) throws IOException {
        if (file.backup() == null) {
            Files.deleteIfExists(file.destination());
            return;
        }
        Path temporary = Files.createTempFile(file.destination().getParent(), ".eqcm-restore-", ".tmp");
        try {
            copyRegularFile(file.backup(), temporary);
            replace(temporary, file.destination());
        } finally {
            deleteTemporary(temporary);
        }
    }

    private static void replace(Path temporary, Path destination) throws IOException {
        try {
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void copyRegularFile(Path source, Path destination) throws IOException {
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            Files.copy(input, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void requireRegularFile(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Expected a regular file at " + file);
        }
    }

    private static void requireLocalDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || !path.equals(path.toRealPath())) {
            throw new IOException("Expected a local folder at " + path);
        }
    }

    private static void deleteTemporary(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("Could not remove temporary copy file {}", path, e);
        }
    }

    public enum Category {
        UI("UI Elements"), HOTKEYS("Hotkeys and other configuration"), LOOT("Advanced Loot Options");

        private final String label;

        Category(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record Choice(String directory, CharacterPersona persona, boolean createIfMissing) {
        public Choice(String directory, CharacterPersona persona) {
            this(directory, persona, false);
        }

        public String label() {
            return persona.name() + " (" + persona.className() + ") · " + persona.server();
        }
    }

    public record Result(int copiedFiles, Path backupDirectory, List<Category> missingCategories) {}

    public record ExportChoice(String id, CharacterPersona persona, String folder) {}

    public record ExportRequest(String choiceId, Set<Category> categories) {
        public ExportRequest {
            categories = Set.copyOf(categories);
        }
    }

    public record ExportBundle(List<ExportFile> files) {
        public ExportBundle {
            files = List.copyOf(files);
        }
    }

    public record FileStamp(long updatedMillis, String digest) {
        public FileStamp {
            Objects.requireNonNull(digest);
        }
    }

    public record FileDescription(Category category, String variant, String filename, FileStamp stamp) {
        public FileDescription {
            Objects.requireNonNull(category);
            Objects.requireNonNull(variant);
            Objects.requireNonNull(filename);
            Objects.requireNonNull(stamp);
        }
    }

    public record PreviewFile(FileDescription source, String destinationName, FileStamp destinationStamp) {}

    public record Preview(List<PreviewFile> files, List<Category> missingCategories, int unchanged) {}

    public record ExportFile(Category category, String variant, byte[] contents, FileDescription description) {
        public ExportFile(Category category, String variant, byte[] contents) {
            this(category, variant, contents, null);
        }

        public ExportFile {
            Objects.requireNonNull(category);
            Objects.requireNonNull(variant);
            Objects.requireNonNull(contents);
        }
    }

    private record SourceFile(Path path, FileDescription description) {}

    private record PlannedFile(Path destination, Path source, PreviewFile preview) {}

    private record Plan(Path root, List<PlannedFile> changes, List<Category> missing, int unchanged) {
        Preview preview() {
            return new Preview(changes.stream().map(PlannedFile::preview).toList(), missing, unchanged);
        }
    }

    private record PersonaFiles(Path root, String stem, Path ui, Path hotkeys, Map<String, LootEntry> loot) {}

    private record LootEntry(Path path, String variant) {}

    private record StagedFile(Path destination, Path temporary, Path backup) {}
}
