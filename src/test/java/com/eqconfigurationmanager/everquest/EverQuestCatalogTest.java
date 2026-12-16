package com.eqconfigurationmanager.everquest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.eqconfigurationmanager.storage.ApplicationDirectories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EverQuestCatalogTest {

    @TempDir
    Path root;

    @Test
    void groupsLegacyAndPersonaFilesByServerAndCharacter() throws IOException {
        Path game = Files.createDirectory(root.resolve("EverQuest"));
        for (String filename : List.of("Aster_vox.ini", "ui_aster_VOX.INI", "Aster_Vox_WAR.ini",
                "UI_Aster_vox_CLR.ini", "UI_Aster_test_WIZ.ini", "eqclient.ini", "Other_vox_JUNK.ini",
                "UI_Other_vox.ini.bak")) {
            Files.writeString(game.resolve(filename), "The scan uses only the filename.");
        }
        Path nested = Files.createDirectory(game.resolve("userdata"));
        Files.createFile(nested.resolve("Other_vox.ini"));
        Files.createDirectory(game.resolve("Directory_vox.ini"));

        var discovered = catalog().add(game).installations().getFirst().characters();

        assertEquals(List.of("test", "vox"), discovered.stream().map(EverQuestCatalog.CharacterConfig::server).toList());
        assertEquals("Aster", discovered.getLast().name());
        assertEquals(List.of("Aster_vox.ini", "Aster_Vox_WAR.ini", "ui_aster_VOX.INI", "UI_Aster_vox_CLR.ini"),
                discovered.getLast().files());
        assertEquals("The scan uses only the filename.", Files.readString(game.resolve("Aster_vox.ini")));
    }

    @Test
    void keepsAdditionalInstallationsAndLastScanAcrossRestarts() throws IOException {
        Path first = Files.createDirectory(root.resolve("Live"));
        Path second = Files.createDirectory(root.resolve("Test Server"));
        Path firstConfig = Files.createFile(first.resolve("Aster_vox.ini"));
        Files.createFile(second.resolve("UI_Aster_test_WAR.ini"));

        var catalog = catalog();
        catalog.add(first);
        catalog.add(second);
        assertEquals(2, catalog.add(second.resolve(".")).installations().size());
        assertTrue(Files.isRegularFile(root.resolve("data/installations.json")));

        Files.move(first, root.resolve("Live offline"));
        var restored = catalog().refresh().installations();
        assertEquals(2, restored.size());
        assertFalse(restored.getFirst().available());
        assertEquals("vox", restored.getFirst().characters().getFirst().server());
        assertTrue(restored.getLast().available());
        assertEquals("test", restored.getLast().characters().getFirst().server());

        Files.move(root.resolve("Live offline"), first);
        Files.delete(firstConfig);
        var rescanned = catalog().refresh().installations().getFirst();
        assertTrue(rescanned.available());
        assertTrue(rescanned.characters().isEmpty());
    }

    @Test
    @EnabledOnOs(OS.MAC)
    void picksUpTheMacTestFolderOnRefresh() throws IOException {
        var catalog = catalog();
        assertTrue(catalog.refresh().installations().isEmpty());

        Path fixture = Files.createDirectory(root.resolve("data/everquest-test"));
        Files.createFile(fixture.resolve("UI_Aster_vox.ini"));

        var installation = catalog.refresh().installations().getFirst();
        assertEquals(fixture.toRealPath().toString(), installation.directory());
        assertEquals("Aster", installation.characters().getFirst().name());
    }

    @Test
    void loadsOriginalCatalogAndKeepsServerPreferencesAcrossRescans() throws IOException {
        Path game = Files.createDirectory(root.resolve("EverQuest"));
        Path fixture = Files.createFile(game.resolve("Aster_vox.ini"));
        Path data = Files.createDirectory(root.resolve("data"));
        JsonMapper.builder().build().writeValue(data.resolve("installations.json").toFile(), Map.of(
                "installations", List.of(new EverQuestCatalog.Installation(game.toRealPath().toString(), List.of(), true))));

        var catalog = catalog();
        var discovered = catalog.refresh();
        assertEquals(List.of(new EverQuestCatalog.Server("vox", true)), discovered.servers());
        catalog.setManagedServers(List.of(new EverQuestCatalog.Server("vox", false)));
        Files.delete(fixture);
        assertEquals(List.of(new EverQuestCatalog.Server("vox", false)), catalog().refresh().servers());
        Files.createFile(fixture);
        Files.createFile(game.resolve("Aster_test.ini"));

        var rescanned = catalog().refresh();
        var installation = rescanned.installations().getFirst();
        assertEquals(2, installation.characters().size());
        assertEquals(List.of("test"), rescanned.managedCharacters(installation).stream()
                .map(EverQuestCatalog.CharacterConfig::server).toList());
        var reenabled = catalog.setManagedServers(List.of(new EverQuestCatalog.Server("vox", true)));
        assertEquals(2, reenabled.managedCharacters(installation).size());
    }

    @Test
    void assignsOneSourcePerCharacterAcrossInstallationsAndLocalRenames() throws IOException {
        Path live = Files.createDirectory(root.resolve("Live"));
        Path copy = Files.createDirectory(root.resolve("Copy"));
        Files.createFile(live.resolve("Aster_vox.ini"));
        Files.createFile(live.resolve("Aster_test.ini"));
        Files.createFile(copy.resolve("UI_aster_VOX_WAR.ini"));
        var catalog = catalog();
        var machineId = catalog.localMachine().id();
        catalog.add(live);
        var initial = catalog.add(copy);
        var testCharacter = initial.installations().getFirst().characters().getFirst();
        var voxCharacter = initial.installations().getFirst().characters().getLast();
        var voxCopy = initial.installations().getLast().characters().getFirst();

        catalog.setMachineName("Game Room");
        catalog.setCharacterSource(voxCharacter, new EverQuestCatalog.MachineSource(true, null));
        catalog.setCharacterSource(testCharacter, new EverQuestCatalog.MachineSource(false, " Upstairs "));
        catalog.setMachineName("Desk PC");
        var reloaded = catalog().refresh();
        assertEquals("Desk PC", reloaded.machineName());
        assertEquals(machineId, catalog().localMachine().id());
        assertEquals("Desk PC (this machine)", reloaded.sourceLabel(voxCopy));
        assertEquals("Upstairs", reloaded.sourceLabel(testCharacter));

        catalog.setCharacterSource(voxCopy, null);
        assertNull(catalog().refresh().sourceFor(voxCharacter));
        assertEquals("Upstairs", catalog().refresh().sourceLabel(testCharacter));
    }

    private EverQuestCatalog catalog() {
        Path data = root.resolve("data");
        var directories = new ApplicationDirectories() {
            @Override
            public Path getOrCreate() throws IOException {
                return Files.createDirectories(data);
            }

            @Override
            public Path macTestInstallation() {
                return data.resolve("everquest-test");
            }
        };
        return new EverQuestCatalog(directories, JsonMapper.builder().build(), ignored -> {});
    }
}
