package com.eqconfigurationmanager.everquest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;

import com.eqconfigurationmanager.everquest.ConfigurationCopy.Category;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.Choice;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.ExportBundle;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.ExportFile;
import com.eqconfigurationmanager.storage.ApplicationDirectories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigurationCopyTest {

    @TempDir
    Path root;

    private EverQuestCatalog catalog;
    private ConfigurationCopy copier;

    @BeforeEach
    void setUp() {
        var directories = new ApplicationDirectories() {
            @Override
            public Path getOrCreate() throws IOException {
                return Files.createDirectories(root.resolve("app-data"));
            }

            @Override
            public Path defaultEverQuestInstallation() {
                return root.resolve("unused");
            }
        };
        catalog = new EverQuestCatalog(directories, JsonMapper.builder().build(), ignored -> {});
        copier = new ConfigurationCopy(catalog, directories);
    }

    @Test
    void renamesAllSelectedFilesAndBacksUpOverwrittenDestinationFiles() throws IOException {
        Path game = Files.createDirectory(root.resolve("EverQuest"));
        write(game, "Dresia_agnarr_MAG.ini", "mage hotkeys");
        write(game, "UI_Dresia_agnarr_MAG.ini", "mage UI");
        write(game, "Dresia_agnarr_CLR.ini", "cleric hotkeys");
        write(game, "Nicest_agnarr_CLR.ini", "old hotkeys");
        write(game, "ui_nicest_agnarr_clr.INI", "old UI");
        write(game, "userdata/LF_AG_Dresia_agnarr.ini", "mage greed");
        write(game, "userdata/LF_Nvr_Dresia_agnarr.ini", "mage never");
        write(game, "userdata/LF_ag_Nicest_agnarr.ini", "old greed");
        write(game, "userdata/LF_AN_Nicest_agnarr.ini", "keep existing need");
        catalog.add(game);

        var result = copier.copy(choice(game, "Dresia", "MAG"), choice(game, "Nicest", "CLR"),
                EnumSet.allOf(Category.class));

        assertEquals(4, result.copiedFiles());
        assertTrue(result.missingCategories().isEmpty());
        assertEquals("mage hotkeys", read(game, "Nicest_agnarr_CLR.ini"));
        assertEquals("mage UI", read(game, "ui_nicest_agnarr_clr.INI"));
        assertEquals("mage greed", read(game, "userdata/LF_ag_Nicest_agnarr.ini"));
        assertEquals("mage never", read(game, "userdata/LF_Nvr_Nicest_agnarr.ini"));
        assertEquals("keep existing need", read(game, "userdata/LF_AN_Nicest_agnarr.ini"));
        assertEquals("cleric hotkeys", read(game, "Dresia_agnarr_CLR.ini"));
        assertEquals("old hotkeys", read(result.backupDirectory(), "Nicest_agnarr_CLR.ini"));
        assertEquals("old UI", read(result.backupDirectory(), "ui_nicest_agnarr_clr.INI"));
        assertEquals("old greed", read(result.backupDirectory(), "userdata/LF_ag_Nicest_agnarr.ini"));
    }

    @Test
    void copiesOnlySelectedCategoriesAcrossInstallations() throws IOException {
        Path from = Files.createDirectory(root.resolve("Gaming PC copy"));
        Path to = Files.createDirectory(root.resolve("Laptop copy"));
        write(from, "Dresia_agnarr_CLR.ini", "new hotkeys");
        write(from, "UI_Dresia_agnarr_CLR.ini", "high resolution");
        write(to, "UI_Nicest_agnarr_CLR.ini", "low resolution");
        catalog.add(from);
        catalog.add(to);

        var result = copier.copy(choice(from, "Dresia", "CLR"), choice(to, "Nicest", "CLR"),
                EnumSet.of(Category.HOTKEYS, Category.LOOT));

        assertEquals(1, result.copiedFiles());
        assertEquals(List.of(Category.LOOT), result.missingCategories());
        assertNull(result.backupDirectory());
        assertEquals("low resolution", read(to, "UI_Nicest_agnarr_CLR.ini"));
        assertEquals("new hotkeys", read(to, "Nicest_agnarr_CLR.ini"));
        assertFalse(Files.exists(to.resolve("userdata")));
    }

    @Test
    void copiesBetweenPersonasWhileLeavingSharedLootInPlace() throws IOException {
        Path game = Files.createDirectory(root.resolve("EverQuest"));
        write(game, "Dresia_agnarr_CLR.ini", "cleric");
        write(game, "Dresia_agnarr_MAG.ini", "magician");
        write(game, "userdata/LF_Nvr_Dresia_agnarr.ini", "shared loot");
        catalog.add(game);

        var result = copier.copy(choice(game, "Dresia", "CLR"), choice(game, "Dresia", "MAG"),
                EnumSet.of(Category.HOTKEYS, Category.LOOT));

        assertEquals(1, result.copiedFiles());
        assertEquals("cleric", read(game, "Dresia_agnarr_MAG.ini"));
        assertEquals("shared loot", read(game, "userdata/LF_Nvr_Dresia_agnarr.ini"));
        assertFalse(Files.exists(result.backupDirectory().resolve("userdata")));
    }

    @Test
    void leavesDestinationAloneIfAnySelectedFileCannotBeCopied() throws IOException {
        Path game = Files.createDirectory(root.resolve("EverQuest"));
        write(game, "UI_Dresia_agnarr_CLR.ini", "source UI");
        write(game, "UI_Nicest_agnarr_CLR.ini", "old UI");
        write(game, "Dresia_agnarr_CLR.ini", "source hotkeys");
        Files.createDirectory(game.resolve("Nicest_agnarr_CLR.ini"));
        catalog.add(game);

        assertThrows(IOException.class, () -> copier.copy(choice(game, "Dresia", "CLR"),
                choice(game, "Nicest", "CLR"), EnumSet.of(Category.UI, Category.HOTKEYS)));
        assertEquals("old UI", read(game, "UI_Nicest_agnarr_CLR.ini"));
    }

    @Test
    void importsIntoAnInstallationWithoutThePersonaAndRejectsUnexpectedPayloads() throws IOException {
        Path game = Files.createDirectory(root.resolve("EverQuest"));
        catalog.add(game);
        var target = new Choice(game.toRealPath().toString(), new CharacterPersona("Nicest", "agnarr", "CLR"), true);
        byte[] content = "new hotkeys".getBytes(StandardCharsets.UTF_8);
        var selected = EnumSet.of(Category.HOTKEYS, Category.LOOT);
        var malicious = new ExportBundle(List.of(new ExportFile(Category.HOTKEYS, "", content),
                new ExportFile(Category.LOOT, "../../invalid", content)));

        assertThrows(IOException.class, () -> copier.copyFromPeer(malicious, target, selected));
        assertFalse(Files.exists(game.resolve("Nicest_agnarr_CLR.ini")));

        var valid = new ExportBundle(List.of(new ExportFile(Category.HOTKEYS, "", content)));
        assertEquals(1, copier.copyFromPeer(valid, target, selected).copiedFiles());
        assertEquals("new hotkeys", read(game, "Nicest_agnarr_CLR.ini"));
        assertEquals(1, ConfigurationCopy.choices(catalog.refresh()).size());
    }

    @Test
    void previewsBothTimestampsAndRejectsChangesAfterReview() throws IOException {
        Path game = Files.createDirectory(root.resolve("EverQuest"));
        write(game, "Dresia_agnarr_CLR.ini", "source hotkeys");
        write(game, "Nicest_agnarr_CLR.ini", "old hotkeys");
        write(game, "UI_Dresia_agnarr_CLR.ini", "same layout");
        write(game, "UI_Nicest_agnarr_CLR.ini", "same layout");
        write(game, "userdata/LF_AN_Dresia_agnarr.ini", "source loot");
        long sourceTime = Instant.parse("2026-01-02T11:00:00Z").toEpochMilli();
        long targetTime = Instant.parse("2026-01-01T11:00:00Z").toEpochMilli();
        Files.setLastModifiedTime(game.resolve("Dresia_agnarr_CLR.ini"), FileTime.fromMillis(sourceTime));
        Files.setLastModifiedTime(game.resolve("Nicest_agnarr_CLR.ini"), FileTime.fromMillis(targetTime));
        catalog.add(game);

        var selected = EnumSet.allOf(Category.class);
        var source = choice(game, "Dresia", "CLR");
        var destination = choice(game, "Nicest", "CLR");
        var preview = copier.preview(source, destination, selected);
        assertEquals(1, preview.unchanged());
        assertEquals(2, preview.files().size());
        var overwrite = preview.files().getFirst();
        assertEquals("Dresia_agnarr_CLR.ini", overwrite.source().filename());
        assertEquals("Nicest_agnarr_CLR.ini", overwrite.destinationName());
        assertEquals(sourceTime, overwrite.source().stamp().updatedMillis());
        assertEquals(targetTime, overwrite.destinationStamp().updatedMillis());
        assertEquals("userdata/LF_AN_Nicest_agnarr.ini", preview.files().getLast().destinationName());
        assertNull(preview.files().getLast().destinationStamp());

        write(game, "Nicest_agnarr_CLR.ini", "changed after review");
        assertThrows(IOException.class, () -> copier.copy(source, destination, selected, preview));
        assertEquals("changed after review", read(game, "Nicest_agnarr_CLR.ini"));
        assertFalse(Files.exists(game.resolve("userdata/LF_AN_Nicest_agnarr.ini")));
    }

    @Test
    void peerPreviewMatchesTheFilesDownloadedForCopy() throws IOException {
        Path game = Files.createDirectory(root.resolve("EverQuest"));
        write(game, "UI_Dresia_agnarr_CLR.ini", "source UI");
        write(game, "UI_Nicest_agnarr_CLR.ini", "old UI");
        catalog.add(game);
        var selected = EnumSet.of(Category.UI);
        var source = copier.exportChoices().getFirst();
        var request = new ConfigurationCopy.ExportRequest(source.id(), selected);
        var destination = choice(game, "Nicest", "CLR");

        var preview = copier.previewFromPeer(copier.exportPreview(request), destination, selected);
        assertEquals("UI_Dresia_agnarr_CLR.ini", preview.files().getFirst().source().filename());
        assertEquals(1, copier.copyFromPeer(copier.export(request), destination, selected, preview).copiedFiles());
        assertEquals("source UI", read(game, "UI_Nicest_agnarr_CLR.ini"));
    }

    private static Choice choice(Path directory, String character, String classCode) throws IOException {
        return new Choice(directory.toRealPath().toString(), new CharacterPersona(character, "agnarr", classCode));
    }

    private static void write(Path root, String relative, String text) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private static String read(Path root, String relative) throws IOException {
        return Files.readString(root.resolve(relative));
    }
}
