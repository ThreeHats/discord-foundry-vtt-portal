package io.github.threehats.portal.capability;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the build-time generator on a small spec, as the build runs it.
 *
 * <p>The generator must stop the build for an OpenAPI shape that it does not read. A shape
 * that it ignores makes an operation with fewer parameters, and no other check sees the loss.
 */
class CapabilityGeneratorTest {

    private static final Path GENERATOR =
            Path.of("src/generator/java/io/github/threehats/portal/codegen/CapabilityGenerator.java");

    private static final String PLAIN_OPERATION = """
        "/things/{thingId}": {
          "get": {
            "operationId": "get_things_thingId", "tags": ["Things"], "x-required-scope": "entity:read",
            "parameters": [
              { "name": "thingId", "in": "path", "required": true, "schema": { "type": "string" } },
              { "name": "userId", "in": "query", "schema": { "type": "string" } }
            ]
          },
          "post": {
            "operationId": "post_things_thingId", "tags": ["Things"], "x-required-scope": "entity:write",
            "parameters": [
              { "name": "thingId", "in": "path", "required": true, "schema": { "type": "string" } }
            ],
            "requestBody": { "content": { "application/json": { "schema": { "type": "object",
              "properties": { "amount": { "type": "number" }, "userId": { "type": "string" } } } } } }
          }
        }
        """;

    @TempDir
    Path work;

    @Test
    void aSpecOfPlainOperationsGenerates() throws Exception {
        Result result = generate("{ \"paths\": {" + PLAIN_OPERATION + "} }");

        assertEquals(0, result.exit, result.output);
        assertTrue(result.output.contains("generated 2 capabilities"), result.output);
    }

    @Test
    void aShapeThatTheGeneratorDoesNotReadStopsTheBuild() throws Exception {
        String spec = "{ \"paths\": {" + PLAIN_OPERATION + """
            ,
            "/a": {
              "parameters": [ { "$ref": "#/components/parameters/userId" } ],
              "get": { "operationId": "get_a", "tags": ["T"], "x-required-scope": "entity:read" }
            },
            "/b": {
              "get": { "operationId": "get_b", "tags": ["T"], "x-required-scope": "entity:read",
                "parameters": [ { "$ref": "#/components/parameters/userId" } ] }
            },
            "/c": {
              "post": { "operationId": "post_c", "tags": ["T"], "x-required-scope": "entity:read",
                "requestBody": { "content": { "multipart/form-data": { "schema": { "type": "object" } } } } }
            },
            "/d": {
              "post": { "operationId": "post_d", "tags": ["T"], "x-required-scope": "entity:read",
                "requestBody": { "content": { "application/json": { "schema": {
                  "allOf": [ { "$ref": "#/components/schemas/Claim" } ] } } } } }
            },
            "/e/{id}": {
              "get": { "operationId": "get_e_id", "tags": ["T"], "x-required-scope": "entity:read" }
            },
            "/f": {
              "get": { "operationId": "get_f", "tags": ["T"], "x-required-scope": "entity:read",
                "parameters": [ { "name": "when", "in": "query", "schema": { "type": "date" } } ] }
            },
            "/g": {
              "post": { "operationId": "post_g", "tags": ["T"], "x-required-scope": "entity:read",
                "requestBody": { "content": { "application/json": { "schema": { "type": "object",
                  "properties": { "userId": { "$ref": "#/components/schemas/UserId" } } } } } } }
            },
            "/h": {
              "get": { "operationId": "get_h", "tags": ["T"], "x-required-scope": "entity:read",
                "parameters": [ { "name": "filter", "in": "query",
                  "content": { "application/json": { "schema": { "type": "object" } } } } ] }
            },
            "/i": {
              "post": { "operationId": "post_i", "tags": ["T"], "x-required-scope": "entity:read",
                "requestBody": { "content": { "application/json": { "schema": {
                  "type": "object", "additionalProperties": true } } } } }
            },
            "/j": {
              "get": { "operationId": "get_j", "tags": ["T"], "x-required-scope": "entity:read",
                "parameters": [ { "name": "session", "in": "cookie", "schema": { "type": "string" } } ] }
            },
            "/k": {
              "get": { "operationId": "get_k", "tags": ["T"], "x-required-scope": "entity:read",
                "parameters": [ { "in": "query", "schema": { "type": "string" } } ] }
            }
            } }
            """;

        Result result = generate(spec);

        assertNotEquals(0, result.exit, "the generator must stop the build:\n" + result.output);
        for (String part : new String[] {
                "/a has parameters at the path level",
                "GET /b has a parameter that is a $ref",
                "POST /c has a request body with no application/json schema",
                "POST /d has a body schema that is a $ref or a joined schema",
                "GET /e/{id} has the slot {id} and no path parameter for it",
                "GET /f has the parameter when with the type \"date\"",
                "POST /g has the body property userId that is a $ref",
                "GET /h has the parameter filter with no schema type",
                "POST /i has a body schema with no properties",
                "GET /j has the parameter session in \"cookie\"",
                "GET /k has a parameter with no name"}) {
            assertTrue(result.output.contains(part), "the message must name: " + part + "\n" + result.output);
        }
        assertTrue(result.output.contains("11 part(s)"), "the plain operations must pass:\n" + result.output);
    }

    private record Result(int exit, String output) {}

    /** Pins the spec text in a new folder and runs the generator in a JVM of its own. */
    private Result generate(String spec) throws Exception {
        Path specDir = Files.createDirectories(work.resolve("spec"));
        byte[] bytes = spec.getBytes(StandardCharsets.UTF_8);
        Files.write(specDir.resolve("openapi.json"), bytes);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        Files.writeString(specDir.resolve("SOURCES.sha256"), sha + "  openapi.json\n");

        Path log = work.resolve("generator.log");
        Process process = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-classpath", System.getProperty("java.class.path"),
                GENERATOR.toString(),
                specDir.toString(), work.resolve("out").toString(), work.resolve("summary.txt").toString())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("the generator did not stop in 120 s");
        }
        return new Result(process.exitValue(), Files.readString(log));
    }
}
