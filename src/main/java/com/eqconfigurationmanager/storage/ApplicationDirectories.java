package com.eqconfigurationmanager.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.springframework.stereotype.Service;

@Service
public class ApplicationDirectories {

    private static final String DIRECTORY_NAME = "EQConfigurationManager";

    public Path getOrCreate() throws IOException {
        return Files.createDirectories(resolve());
    }

    public Path defaultEverQuestInstallation() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            String publicDirectory = System.getenv("PUBLIC");
            Path base = publicDirectory == null || publicDirectory.isBlank()
                    ? Path.of(System.getenv().getOrDefault("SystemDrive", "C:") + "\\Users\\Public")
                    : Path.of(publicDirectory);
            return base.resolve(Path.of("Daybreak Game Company", "Installed Games", "EverQuest"));
        }
        if (os.startsWith("mac")) {
            return resolve().resolve("everquest-test");
        }
        return null;
    }

    private Path resolve() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        Path home = Path.of(System.getProperty("user.home"));

        if (os.startsWith("windows")) {
            String localAppData = System.getenv("LOCALAPPDATA");
            Path base = localAppData == null || localAppData.isBlank()
                    ? home.resolve(Path.of("AppData", "Local"))
                    : Path.of(localAppData);
            return base.resolve(DIRECTORY_NAME);
        }
        if (os.startsWith("mac")) {
            return home.resolve(Path.of("Library", "Application Support", DIRECTORY_NAME));
        }
        return home.resolve(".eq-configuration-manager");
    }
}
