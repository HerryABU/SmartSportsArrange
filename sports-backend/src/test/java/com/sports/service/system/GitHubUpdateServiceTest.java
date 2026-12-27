package com.sports.service.system;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GitHubUpdateServiceTest {

    @TempDir
    Path tempDir;

    private GitHubUpdateService service(String apiUrl) {
        GitHubUpdateService svc = new GitHubUpdateService(JsonMapper.builder().build());
        ReflectionTestUtils.setField(svc, "enabled", true);
        ReflectionTestUtils.setField(svc, "apiUrl", apiUrl);
        ReflectionTestUtils.setField(svc, "repo", "HerryABU/SmartSportsArrange");
        ReflectionTestUtils.setField(svc, "connectTimeoutSeconds", 3);
        ReflectionTestUtils.setField(svc, "readTimeoutSeconds", 5);
        return svc;
    }

    @Test
    void versionCompareHandlesTagPrefixesAndNumericSegments() {
        assertEquals("3.1.0", GitHubUpdateService.normalizeVersion("v3.1.0"));
        assertEquals("3.1.0", GitHubUpdateService.normalizeVersion("V3.1.0-beta.2"));
        assertTrue(GitHubUpdateService.compareVersions("v3.10.0", "3.9.9") > 0);
        assertTrue(GitHubUpdateService.compareVersions("3.1.0", "3.0.4") > 0);
        assertTrue(GitHubUpdateService.compareVersions("3.0.4", "3.1.0") < 0);
        assertEquals(0, GitHubUpdateService.compareVersions("v3.1.0", "3.1.0"));
    }

    @Test
    void checkParsesLatestReleaseAndSelectsJarAsset() throws Exception {
        byte[] payload = "FAKE-JAR-CONTENT-1234567890".getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/releases/latest", ex -> {
            String json = """
                    {"tag_name":"v9.9.9","name":"Release 9.9.9","body":"新功能说明",
                     "html_url":"https://github.com/HerryABU/SmartSportsArrange/releases/tag/v9.9.9",
                     "published_at":"2026-12-27T00:00:00Z","prerelease":false,
                     "assets":[{"name":"sports-9.9.9.jar","size":%d,
                       "browser_download_url":"http://127.0.0.1:%d/download/sports-9.9.9.jar"}]}
                    """.formatted(payload.length, server.getAddress().getPort());
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = ex.getResponseBody()) { out.write(bytes); }
        });
        server.createContext("/download/sports-9.9.9.jar", ex -> {
            ex.sendResponseHeaders(200, payload.length);
            try (OutputStream out = ex.getResponseBody()) { out.write(payload); }
        });
        server.start();
        String oldUserDir = System.getProperty("user.dir");
        try {
            System.setProperty("user.dir", tempDir.toString());
            GitHubUpdateService svc = service("http://127.0.0.1:" + server.getAddress().getPort() + "/releases/latest");

            Map<String, Object> checked = svc.check(true);
            assertEquals(Boolean.TRUE, checked.get("updateAvailable"));
            assertEquals("9.9.9", checked.get("latestVersion"));
            assertEquals("sports-9.9.9.jar", checked.get("assetName"));
            assertEquals("新功能说明", checked.get("releaseNotes"));
            assertEquals(Boolean.FALSE, checked.get("staged"));

            Map<String, Object> downloaded = svc.download();
            assertEquals(Boolean.TRUE, downloaded.get("ready"));
            assertEquals(Boolean.TRUE, downloaded.get("staged"));
            Path staged = tempDir.resolve("data/updates/sports-9.9.9.jar");
            assertTrue(Files.isRegularFile(staged));
            assertArrayEquals(payload, Files.readAllBytes(staged));

            Map<String, Object> checkedAgain = svc.check(true);
            assertEquals(Boolean.TRUE, checkedAgain.get("staged"));
        } finally {
            System.setProperty("user.dir", oldUserDir);
            server.stop(0);
        }
    }

    @Test
    void checkNeverThrowsWhenGitHubUnreachable() {
        GitHubUpdateService svc = service("http://127.0.0.1:1/unreachable");
        Map<String, Object> info = svc.check(true);
        assertEquals(Boolean.FALSE, info.get("updateAvailable"));
        assertNotNull(info.get("error"));
    }
}
