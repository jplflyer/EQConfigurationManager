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

    public Path macTestInstallation() {
        return resolve().resolve("everquest-test");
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
