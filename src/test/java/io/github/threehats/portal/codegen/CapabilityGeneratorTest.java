package io.github.threehats.portal.codegen;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the capability generator the way the build does, in single-file source
 * mode, against a small spec in a temporary folder.
 */
class CapabilityGeneratorTest {

    private static final Path GENERATOR =
            Path.of("src/generator/java/io/github/threehats/portal/codegen/CapabilityGenerator.java");

    @TempDir
    Path dir;

    private record Result(int exitCode, String stdout, String stderr) { }

    @Test
    @DisplayName("an operation with no x-required-scope stops the build and is named")
    void missingScopeFailsWithTheOperationId() throws Exception {
        Result result = generate("""
                {
                  "info": {"version": "test"},
                  "paths": {
                    "/get": {"get": {"operationId": "get_get", "tags": ["Entity"],
                                     "x-required-scope": "entity:read"}},
                    "/roll": {"post": {"operationId": "post_roll", "tags": ["Roll"]}}
                  }
                }
                """);
        assertEquals(1, result.exitCode(), result.stderr());
        assertTrue(result.stderr().contains("post_roll"), result.stderr());
        assertTrue(result.stderr().contains("POST /roll"), result.stderr());
        assertFalse(result.stderr().contains("get_get"), result.stderr());
    }

    @Test
    @DisplayName("the documented no-scope routes need no x-required-scope")
    void documentedNoScopeRoutesPass() throws Exception {
        Result result = generate("""
                {
                  "info": {"version": "test"},
                  "paths": {
                    "/get": {"get": {"operationId": "get_get", "tags": ["Entity"],
                                     "x-required-scope": "entity:read"}},
                    "/key": {"get": {"operationId": "get_key", "tags": ["Auth"]}},
                    "/audit-log": {"get": {"operationId": "get_audit_log", "tags": ["Utility"]}},
                    "/batch": {"post": {"operationId": "post_batch", "tags": ["Utility"]}},
                    "/auth/key-request": {"post": {"operationId": "post_auth_key_request", "tags": ["Auth"]}}
                  }
                }
                """);
        assertEquals(0, result.exitCode(), result.stderr());
        String generated = Files.readString(dir.resolve(
                "out/io/github/threehats/portal/capability/generated/GeneratedCapabilities.java"));
        assertTrue(generated.contains("\"entity:read\""), "the scope must reach the emitted source");
        assertTrue(result.stdout().contains("4 without a scope"), result.stdout());
    }

    @Test
    @DisplayName("a spec that does not match SOURCES.sha256 stops the build")
    void changedSpecFailsTheChecksum() throws Exception {
        Path specDir = writeSpec("{\"info\": {}, \"paths\": {}}");
        Files.writeString(specDir.resolve("openapi.json"), "{\"info\": {}, \"paths\": {} }");
        Result result = run(specDir);
        assertEquals(1, result.exitCode(), result.stderr());
        assertTrue(result.stderr().contains("fetch-relay-spec.sh"), result.stderr());
    }

    @Test
    @DisplayName("the tag in SOURCES.sha256 wins over info.version of the spec")
    void tagOfTheSourceLineIsTheSpecVersion() throws Exception {
        Path specDir = writeSpec("{\"info\": {\"version\": \"dev\"}, \"paths\": {}}");
        Path sources = specDir.resolve("SOURCES.sha256");
        Files.writeString(sources, "# source: tag 4.0.0, https://example.invalid/openapi.json\n"
                + Files.readString(sources));
        Result result = run(specDir);
        assertEquals(0, result.exitCode(), result.stderr());
        assertTrue(generated().contains("SPEC_VERSION = \"4.0.0\";"), generated());
    }

    @Test
    @DisplayName("with no tag in SOURCES.sha256, info.version is the spec version")
    void infoVersionIsTheSpecVersionWithNoTag() throws Exception {
        Result result = generate("{\"info\": {\"version\": \"test\"}, \"paths\": {}}");
        assertEquals(0, result.exitCode(), result.stderr());
        assertTrue(generated().contains("SPEC_VERSION = \"test\";"), generated());
    }

    private String generated() throws IOException {
        return Files.readString(dir.resolve(
                "out/io/github/threehats/portal/capability/generated/GeneratedCapabilities.java"));
    }

    private Result generate(String spec) throws Exception {
        return run(writeSpec(spec));
    }

    private Path writeSpec(String spec) throws Exception {
        Path specDir = Files.createDirectories(dir.resolve("spec"));
        byte[] bytes = spec.getBytes(StandardCharsets.UTF_8);
        Files.write(specDir.resolve("openapi.json"), bytes);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        Files.writeString(specDir.resolve("SOURCES.sha256"), "# test\n" + sha + "  openapi.json\n");
        return specDir;
    }

    private Result run(Path specDir) throws IOException, InterruptedException {
        assertTrue(Files.exists(GENERATOR), "run the test from the project root");
        String classpath = Stream.of(ObjectMapper.class, JsonParser.class, JsonProperty.class)
                .map(CapabilityGeneratorTest::location)
                .distinct()
                .collect(Collectors.joining(File.pathSeparator));
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process process = new ProcessBuilder(List.of(java, "-classpath", classpath, GENERATOR.toString(),
                specDir.toString(), dir.resolve("out").toString(), dir.resolve("summary.txt").toString()))
                .redirectOutput(dir.resolve("stdout.txt").toFile())
                .redirectError(dir.resolve("stderr.txt").toFile())
                .start();
        assertTrue(process.waitFor(120, TimeUnit.SECONDS), "the generator did not finish");
        return new Result(process.exitValue(),
                Files.readString(dir.resolve("stdout.txt")),
                Files.readString(dir.resolve("stderr.txt")));
    }

    private static String location(Class<?> type) {
        try {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
