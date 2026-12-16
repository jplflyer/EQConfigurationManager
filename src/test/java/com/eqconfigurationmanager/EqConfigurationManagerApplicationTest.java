package com.eqconfigurationmanager;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import com.eqconfigurationmanager.storage.ApplicationDirectories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EqConfigurationManagerApplicationTest {

    @TempDir
    Path root;

    @Test
    void startsAndServesIdentity() throws Exception {
        var directories = new ApplicationDirectories() {
            @Override
            public Path getOrCreate() throws IOException {
                return Files.createDirectories(root.resolve("app-data"));
            }

            @Override
            public Path defaultEverQuestInstallation() {
                return root.resolve("EverQuest");
            }
        };
        try (var context = new SpringApplicationBuilder(EqConfigurationManagerApplication.class)
                .headless(false)
                .initializers((GenericApplicationContext application) -> application.registerBean(
                        "testApplicationDirectories", ApplicationDirectories.class, () -> directories,
                        definition -> definition.setPrimary(true)))
                .run("--app.desktop.enabled=false", "--app.discovery.enabled=false",
                        "--server.address=127.0.0.1", "--server.port=0")) {
            assertEquals(directories, context.getBean(ApplicationDirectories.class));
            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/identity"))
                    .timeout(Duration.ofSeconds(5))
                    .build();
            var response = context.getBean(HttpClient.class)
                    .send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());
            assertEquals("application/json", response.headers().firstValue("Content-Type").orElseThrow());
            var identity = context.getBean(JsonMapper.class).readTree(response.body());
            assertEquals("EQ Configuration Manager", identity.path("name").stringValue());
            assertTrue(identity.path("version").stringValue().matches("\\d+\\.\\d+\\.\\d+.*"));
        }
    }
}
