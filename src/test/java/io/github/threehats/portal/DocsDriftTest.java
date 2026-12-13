package io.github.threehats.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Keeps the facts that the setup documents repeat equal to the files they describe. */
class DocsDriftTest {

    private static final Pattern PASSWORD_PLACEHOLDER = Pattern.compile("change_this_\\w+");
    private static final Pattern COMPOSE_RELAY_URL = Pattern.compile("\\$\\{RELAY_URL:-([^}]+)}");
    private static final Pattern PROPERTIES_RELAY_URL = Pattern.compile("(?m)^relay\\.default\\.url=\\$\\{RELAY_URL:([^}]+)}$");
    private static final Pattern CONFIG_RELAY_URL =
        Pattern.compile("@WithName\\(\"relay\\.default\\.url\"\\)\\s*@WithDefault\\(\"([^\"]+)\"\\)");
    private static final Pattern README_RELAY_URL = Pattern.compile("(?m)^\\| `RELAY_URL` \\| No \\| `([^`]+)` \\|");
    private static final Pattern DESTRUCTIVE_ROW = Pattern.compile("(?m)^\\| `destructive` \\|(.+)$");
    private static final Pattern CODE_SPAN = Pattern.compile("`([^`]+)`");
    private static final Pattern POM_VERSION =
        Pattern.compile("<artifactId>discord-foundry-vtt-portal</artifactId>\\s*<version>([^<]+)</version>");
    private static final Pattern PORTAL_IMAGE =
        Pattern.compile("(?m)^  portal:\\R\\s+image: threehats/discord-foundry-vtt-portal:(\\S+)$");

    @Test
    void everyFileGivesTheSameDefaultRelayUrl() throws IOException {
        String expected = first(PROPERTIES_RELAY_URL, "src/main/resources/application.properties");
        assertEquals(expected, first(CONFIG_RELAY_URL, "src/main/java/io/github/threehats/portal/config/BotConfig.java"));
        assertEquals(expected, first(COMPOSE_RELAY_URL, "docker-compose.yml"));
        assertEquals(expected, first(README_RELAY_URL, "README.md"));
    }

    private static String first(Pattern pattern, String file) throws IOException {
        Matcher m = pattern.matcher(Files.readString(Path.of(file)));
        assertTrue(m.find(), file + " does not give the default relay URL");
        return m.group(1);
    }

    @Test
    void setupDocsUseThePasswordPlaceholderOfEnvExample() throws IOException {
        Set<String> placeholders = new TreeSet<>();
        for (String file : new String[] {".env.example", "README.md", "TESTING.md"}) {
            Matcher m = PASSWORD_PLACEHOLDER.matcher(Files.readString(Path.of(file)));
            while (m.find()) {
                placeholders.add(m.group());
            }
        }
        assertEquals(Set.of("change_this_in_production"), placeholders);
    }

    @Test
    void composeUsesTheImageOfThePomVersion() throws IOException {
        Matcher version = POM_VERSION.matcher(Files.readString(Path.of("pom.xml")));
        assertTrue(version.find(), "pom.xml does not give the project version");
        Matcher image = PORTAL_IMAGE.matcher(Files.readString(Path.of("docker-compose.yml")));
        assertTrue(image.find(), "the portal service of docker-compose.yml does not use the published image");
        assertEquals(version.group(1), image.group(1), "docker-compose.yml gives the wrong image tag");
    }

    @Test
    void overlaySchemaNamesOnlyDestructiveEntriesAsDestructiveExamples() throws IOException {
        Matcher row = DESTRUCTIVE_ROW.matcher(Files.readString(Path.of("docs/OVERLAY-SCHEMA.md")));
        assertTrue(row.find(), "docs/OVERLAY-SCHEMA.md has no destructive row");
        JsonNode capabilities = new ObjectMapper()
            .readTree(Path.of("src/main/resources/capabilities/overlay.json").toFile())
            .path("capabilities");
        Matcher id = CODE_SPAN.matcher(row.group(1));
        int examples = 0;
        while (id.find()) {
            examples++;
            assertEquals("destructive", capabilities.path(id.group(1)).path("access").asText(),
                id.group(1) + " is not a destructive overlay entry");
        }
        assertTrue(examples > 0, "the destructive row names no overlay entry");
    }
}
