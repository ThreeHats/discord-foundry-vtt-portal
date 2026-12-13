package io.github.threehats.portal.codegen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Build-time generator for the capability registry.
 *
 * <p>It reads one file: the relay {@code openapi.json} that
 * {@code scripts/fetch-relay-spec.sh} pins in {@code src/generator/resources/relay/},
 * with its hash in {@code SOURCES.sha256}. Each operation becomes one capability,
 * and its {@code x-required-scope} key is the scope that the capability needs.
 * The build does not go on the network, and the runtime jar does not contain
 * the document.
 *
 * <p>Run in single-file source mode:
 * {@code java -classpath <jackson> src/generator/java/io/github/threehats/portal/codegen/CapabilityGenerator.java <specDir> <outDir> <summaryFile>}
 */
public final class CapabilityGenerator {

    private static final String GEN_PACKAGE = "io.github.threehats.portal.capability.generated";
    private static final String GEN_CLASS = "GeneratedCapabilities";

    private static final Set<String> HTTP_METHODS =
            Set.of("get", "post", "put", "patch", "delete", "head", "options");

    /**
     * The operations that answer with bytes. The relay's document declares
     * {@code application/json} for all four, so this cannot be derived.
     */
    private static final Set<String> BINARY_PATHS =
            Set.of("/sheet", "/scene/image", "/scene/image/raw", "/download");

    // The relay registers these routes with no scope gate. /batch checks the scope
    // of each operation in its handler. Any other operation with no scope stops the build.
    private static final Set<String> NO_SCOPE_ROUTES = Set.of("GET /key", "DELETE /key", "GET /audit-log", "POST /batch");

    /** The path prefix of the key request routes, which need no key. */
    private static final List<String> NO_SCOPE_PREFIXES = List.of("/auth/");

    /**
     * The operations whose path has a slot with no path parameter in the document. The overlay
     * excludes each one, thus the bot never fills the slot.
     */
    private static final Set<String> SLOTS_WITHOUT_PARAMETER = Set.of("get_contents_path");

    /** The schema types that the generator gives a {@code ParamType} of their own. */
    private static final Set<String> KNOWN_TYPES =
            Set.of("string", "integer", "number", "boolean", "array", "object");

    /** The places of a parameter that the bot can send. A body field is a property, not a parameter. */
    private static final Set<String> PARAMETER_PLACES = Set.of("query", "path", "header");

    /** The schema keys that join or point to other schemas. The generator reads none of them. */
    private static final List<String> COMPOSITION_KEYS = List.of("$ref", "allOf", "oneOf", "anyOf");

    private static final Pattern SLOT = Pattern.compile("\\{([^}]*)}");

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("usage: CapabilityGenerator <specDir> <outDir> <summaryFile>");
            System.exit(2);
        }
        Path specDir = Path.of(args[0]);
        Path outDir = Path.of(args[1]);
        Path summaryFile = Path.of(args[2]);

        verifyChecksums(specDir);

        Path specFile = specDir.resolve("openapi.json");
        String specSha = sha256(Files.readAllBytes(specFile));

        JsonNode spec = new ObjectMapper().readTree(specFile.toFile());
        List<Cap> caps = readOperations(spec);
        requireScopes(caps);

        caps.sort(Comparator.comparing((Cap c) -> c.tag)
                .thenComparing(c -> c.path)
                .thenComparing(c -> c.method));

        String source = emit(caps, specVersion(spec, specDir), specSha);
        Path target = outDir;
        for (String part : GEN_PACKAGE.split("\\.")) {
            target = target.resolve(part);
        }
        Files.createDirectories(target);
        Files.writeString(target.resolve(GEN_CLASS + ".java"), source, StandardCharsets.UTF_8);

        String summary = summarize(caps, target.resolve(GEN_CLASS + ".java"));
        Files.createDirectories(summaryFile.getParent());
        Files.writeString(summaryFile, summary, StandardCharsets.UTF_8);
        System.out.println(summary);
    }

    private static final Pattern SOURCE_TAG = Pattern.compile("^#\\s*source:\\s*tag\\s+([^,\\s]+)");

    /**
     * The relay version that the spec is from. The spec file of a relay tag can
     * have the placeholder version of a build with no version, thus the tag in
     * SOURCES.sha256 wins. A spec from a local relay tree has no tag, and its
     * {@code info.version} applies.
     */
    private static String specVersion(JsonNode spec, Path specDir) throws IOException {
        for (String line : Files.readAllLines(specDir.resolve("SOURCES.sha256"))) {
            Matcher tag = SOURCE_TAG.matcher(line.trim());
            if (tag.find()) {
                return tag.group(1);
            }
        }
        return spec.path("info").path("version").asText("");
    }

    // ---------------------------------------------------------------- checksums

    private static void verifyChecksums(Path specDir) throws IOException {
        Path list = specDir.resolve("SOURCES.sha256");
        if (!Files.exists(list)) {
            fail("Missing " + list + ". " + REFRESH);
        }
        List<String> problems = new ArrayList<>();
        for (String line : Files.readAllLines(list)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split("\\s+", 2);
            if (parts.length != 2) {
                problems.add("unreadable line: " + trimmed);
                continue;
            }
            String expected = parts[0];
            String name = parts[1].trim();
            if (name.startsWith("*")) {
                name = name.substring(1);
            }
            Path file = specDir.resolve(name);
            if (!Files.exists(file)) {
                problems.add(name + " is listed but missing");
                continue;
            }
            String actual = sha256(Files.readAllBytes(file));
            if (!actual.equalsIgnoreCase(expected)) {
                problems.add(name + "\n    recorded " + expected + "\n    actual   " + actual);
            }
        }
        if (!problems.isEmpty()) {
            fail("The pinned relay spec does not match SOURCES.sha256:\n  "
                    + String.join("\n  ", problems)
                    + "\n\nDo not edit openapi.json by hand. " + REFRESH
                    + "\nThe capability drift test then names each operation that the new spec added.");
        }
    }

    private static final String REFRESH = "Pin the spec again with scripts/fetch-relay-spec.sh <tag>,"
            + " or with scripts/fetch-relay-spec.sh --local <relay tree> <label>.";

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------------------------------------------------------- openapi

    /** One operation, ready to emit. */
    private static final class Cap {
        String id;
        String method;
        String path;
        String tag;
        String summary;
        boolean binary;
        String scope;
        final List<Param> params = new ArrayList<>();
    }

    private record Param(String name, String type, boolean required, String in, String description) { }

    /**
     * Reads each operation of the document.
     *
     * <p>The generator reads the {@code parameters} of an operation and the properties of its
     * {@code application/json} body, and no other shape. A shape that it does not read stops
     * the build. Without the stop, the operation would lose parameters with no message, and a
     * lost {@code userId} lets a player call run with GM authority.
     */
    private static List<Cap> readOperations(JsonNode spec) {
        List<Cap> caps = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        List<String> unread = new ArrayList<>();
        JsonNode paths = spec.path("paths");

        for (Map.Entry<String, JsonNode> pathEntry : paths.properties()) {
            String path = pathEntry.getKey();
            if (pathEntry.getValue().has("$ref")) {
                unread.add(path + " is a $ref to a different path item");
            }
            if (pathEntry.getValue().has("parameters")) {
                unread.add(path + " has parameters at the path level");
            }
            for (Map.Entry<String, JsonNode> opEntry : pathEntry.getValue().properties()) {
                String method = opEntry.getKey();
                if (!HTTP_METHODS.contains(method.toLowerCase(java.util.Locale.ROOT))) {
                    continue;
                }
                JsonNode op = opEntry.getValue();

                Cap cap = new Cap();
                cap.method = method.toUpperCase(java.util.Locale.ROOT);
                cap.path = path;
                cap.id = op.path("operationId").asText("");
                if (cap.id.isEmpty()) {
                    fail("No operationId on " + cap.method + " " + path);
                }
                if (!ids.add(cap.id)) {
                    fail("Duplicate operationId " + cap.id + " on " + cap.method + " " + path);
                }
                cap.tag = op.path("tags").isArray() && op.path("tags").size() > 0
                        ? op.path("tags").get(0).asText("") : "";
                cap.summary = op.path("summary").asText("");
                cap.binary = BINARY_PATHS.contains(path);

                String where = cap.method + " " + path;
                for (JsonNode p : op.path("parameters")) {
                    if (composed(p) || composed(p.path("schema"))) {
                        unread.add(where + " has a parameter that is a $ref or a joined schema");
                        continue;
                    }
                    String name = p.path("name").asText("");
                    String in = p.path("in").asText("");
                    JsonNode type = p.path("schema").path("type");
                    if (name.isEmpty()) {
                        unread.add(where + " has a parameter with no name");
                        continue;
                    }
                    if (!PARAMETER_PLACES.contains(in)) {
                        unread.add(where + " has the parameter " + name + " in \"" + in
                                + "\", which is not query, path or header");
                        continue;
                    }
                    if (type.isMissingNode() || type.isNull()) {
                        // A parameter with "content", or with a schema of any type, would
                        // become a text parameter with no message.
                        unread.add(where + " has the parameter " + name + " with no schema type");
                        continue;
                    }
                    checkType(unread, where, name, type);
                    cap.params.add(new Param(
                            name,
                            type.asText(null),
                            p.path("required").asBoolean(false),
                            in,
                            p.path("description").asText("")));
                }

                JsonNode requestBody = op.path("requestBody");
                JsonNode body = requestBody.path("content").path("application/json").path("schema");
                if (composed(requestBody)) {
                    unread.add(where + " has a request body that is a $ref");
                } else if (!requestBody.isMissingNode() && body.isMissingNode()) {
                    unread.add(where + " has a request body with no application/json schema");
                } else if (composed(body)) {
                    unread.add(where + " has a body schema that is a $ref or a joined schema");
                } else if (!body.isMissingNode() && !body.path("properties").isObject()) {
                    // A map or an array as the body gives no parameter, userId included.
                    unread.add(where + " has a body schema with no properties");
                }
                Set<String> requiredBody = new LinkedHashSet<>();
                for (JsonNode r : body.path("required")) {
                    requiredBody.add(r.asText());
                }
                for (Map.Entry<String, JsonNode> prop : body.path("properties").properties()) {
                    if (composed(prop.getValue())) {
                        unread.add(where + " has the body property " + prop.getKey()
                                + " that is a $ref or a joined schema");
                        continue;
                    }
                    checkType(unread, where, prop.getKey(), prop.getValue().path("type"));
                    cap.params.add(new Param(
                            prop.getKey(),
                            prop.getValue().path("type").asText(null),
                            requiredBody.contains(prop.getKey()),
                            "body",
                            prop.getValue().path("description").asText("")));
                }

                if (!SLOTS_WITHOUT_PARAMETER.contains(cap.id)) {
                    Matcher slot = SLOT.matcher(path);
                    while (slot.find()) {
                        String name = slot.group(1);
                        boolean declared = cap.params.stream()
                                .anyMatch(p -> "path".equals(p.in()) && p.name().equals(name));
                        if (!declared) {
                            unread.add(where + " has the slot {" + name + "} and no path parameter for it");
                        }
                    }
                }

                String scope = op.path("x-required-scope").asText("");
                cap.scope = scope.isEmpty() ? null : scope;
                caps.add(cap);
            }
        }
        if (!unread.isEmpty()) {
            fail(unread.size() + " part(s) of the relay spec have a shape that the generator does not read:\n  "
                    + String.join("\n  ", unread)
                    + "\n\nThe generated operation would lose these parameters. Teach readOperations the"
                    + " shape, or pin a spec that writes each parameter in full on its operation.");
        }
        return caps;
    }

    /** True when the node points to a different schema or joins schemas. */
    private static boolean composed(JsonNode node) {
        for (String key : COMPOSITION_KEYS) {
            if (node.has(key)) {
                return true;
            }
        }
        return false;
    }

    /** Names a schema type that would become a text parameter with no message. */
    private static void checkType(List<String> unread, String where, String name, JsonNode type) {
        if (type.isMissingNode() || type.isNull()) {
            return;
        }
        if (!type.isTextual() || !KNOWN_TYPES.contains(type.asText())) {
            unread.add(where + " has the parameter " + name + " with the type " + type
                    + ", which the generator does not know");
        }
    }

    /** Stops the build for an operation that has no scope and is not a documented no-scope route. */
    private static void requireScopes(List<Cap> caps) {
        List<String> missing = new ArrayList<>();
        for (Cap cap : caps) {
            if (cap.scope == null && !isNoScopeRoute(cap)) {
                missing.add(cap.id + "  " + cap.method + " " + cap.path);
            }
        }
        if (!missing.isEmpty()) {
            fail(missing.size() + " operation(s) have no x-required-scope:\n  "
                    + String.join("\n  ", missing)
                    + "\n\nThe pinned relay spec must give a scope for each gated operation. Pin a spec"
                    + " from a relay that writes x-required-scope. If the relay registers the route"
                    + " without a scope gate on purpose, add it to NO_SCOPE_ROUTES in the generator.");
        }
    }

    private static boolean isNoScopeRoute(Cap cap) {
        if (NO_SCOPE_ROUTES.contains(cap.method + " " + cap.path)) {
            return true;
        }
        for (String prefix : NO_SCOPE_PREFIXES) {
            if (cap.path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------- emit

    private static String emit(List<Cap> caps, String specVersion, String specSha) {
        Map<String, List<Cap>> byTag = new LinkedHashMap<>();
        for (Cap cap : caps) {
            byTag.computeIfAbsent(cap.tag.isEmpty() ? "Untagged" : cap.tag, k -> new ArrayList<>()).add(cap);
        }

        StringBuilder out = new StringBuilder(256 * 1024);
        out.append("package ").append(GEN_PACKAGE).append(";\n\n")
                .append("import io.github.threehats.portal.capability.Capability;\n")
                .append("import io.github.threehats.portal.capability.In;\n")
                .append("import io.github.threehats.portal.capability.ParamSpec;\n")
                .append("import io.github.threehats.portal.capability.ParamType;\n\n")
                .append("import java.util.ArrayList;\n")
                .append("import java.util.LinkedHashMap;\n")
                .append("import java.util.List;\n")
                .append("import java.util.Map;\n\n")
                .append("/**\n")
                .append(" * GENERATED FILE - DO NOT EDIT.\n")
                .append(" *\n")
                .append(" * <p>Produced by {@code io.github.threehats.portal.codegen.CapabilityGenerator} from\n")
                .append(" * {@code src/generator/resources/relay/openapi.json}. Each scope comes from the\n")
                .append(" * {@code x-required-scope} key of its operation.\n")
                .append(" * Edit the generator or pin a new spec, never this file.\n")
                .append(" */\n")
                .append("public final class ").append(GEN_CLASS).append(" {\n\n")
                .append("    /** {@code info.version} of the spec this was generated from. */\n")
                .append("    public static final String SPEC_VERSION = ").append(quote(specVersion)).append(";\n\n")
                .append("    /** SHA-256 of the pinned openapi.json, so a regenerated registry is visible. */\n")
                .append("    public static final String SPEC_SHA256 = ").append(quote(specSha)).append(";\n\n")
                .append("    /** Number of operations the spec declared. */\n")
                .append("    public static final int OPERATION_COUNT = ").append(caps.size()).append(";\n\n")
                .append("    private static final List<Capability> ALL = build();\n")
                .append("    private static final Map<String, Capability> BY_ID = index();\n\n")
                .append("    private ").append(GEN_CLASS).append("() {\n    }\n\n")
                .append("    /** Every relay operation, ordered by tag, then path, then method. */\n")
                .append("    public static List<Capability> all() {\n        return ALL;\n    }\n\n")
                .append("    /** One capability by its {@code operationId}, or null. */\n")
                .append("    public static Capability byId(String id) {\n        return BY_ID.get(id);\n    }\n\n")
                .append("    private static List<Capability> build() {\n")
                .append("        List<Capability> out = new ArrayList<>(").append(caps.size()).append(");\n");
        for (String tag : byTag.keySet()) {
            out.append("        ").append(adderName(tag)).append("(out);\n");
        }
        out.append("        return List.copyOf(out);\n    }\n\n")
                .append("    private static Map<String, Capability> index() {\n")
                .append("        Map<String, Capability> map = new LinkedHashMap<>();\n")
                .append("        for (Capability c : ALL) {\n            map.put(c.id(), c);\n        }\n")
                .append("        return Map.copyOf(map);\n    }\n\n")
                .append("    private static ParamSpec p(String name, ParamType type, boolean required,"
                        + " In in, String description) {\n")
                .append("        return new ParamSpec(name, type, required, in, description);\n    }\n");

        for (Map.Entry<String, List<Cap>> entry : byTag.entrySet()) {
            out.append("\n    /** ").append(entry.getValue().size()).append(" operation(s) tagged ")
                    .append(entry.getKey()).append(". */\n")
                    .append("    private static void ").append(adderName(entry.getKey()))
                    .append("(List<Capability> out) {\n");
            for (Cap cap : entry.getValue()) {
                emitCapability(out, cap);
            }
            out.append("    }\n");
        }
        out.append("}\n");
        return out.toString();
    }

    private static void emitCapability(StringBuilder out, Cap cap) {
        out.append("        out.add(new Capability(\n")
                .append("                ").append(quote(cap.id)).append(",\n")
                .append("                ").append(quote(cap.method)).append(",\n")
                .append("                ").append(quote(cap.path)).append(",\n")
                .append("                ").append(quote(cap.tag)).append(",\n")
                .append("                ").append(quote(cap.summary)).append(",\n");
        if (cap.params.isEmpty()) {
            out.append("                List.of(),\n");
        } else {
            out.append("                List.of(\n");
            for (int i = 0; i < cap.params.size(); i++) {
                Param p = cap.params.get(i);
                out.append("                        p(").append(quote(p.name()))
                        .append(", ParamType.").append(paramTypeConstant(p.type()))
                        .append(", ").append(p.required())
                        .append(", In.").append(inConstant(p.in()))
                        .append(", ").append(quote(p.description())).append(')')
                        .append(i == cap.params.size() - 1 ? "" : ",").append('\n');
            }
            out.append("                ),\n");
        }
        out.append("                ").append(cap.binary).append(",\n")
                .append("                ").append(cap.scope == null ? "null" : quote(cap.scope)).append("));\n");
    }

    private static String paramTypeConstant(String schemaType) {
        if (schemaType == null) {
            return "STRING";
        }
        return switch (schemaType) {
            case "integer" -> "INTEGER";
            case "number" -> "NUMBER";
            case "boolean" -> "BOOLEAN";
            case "array" -> "ARRAY";
            case "object" -> "OBJECT";
            default -> "STRING";
        };
    }

    private static String inConstant(String in) {
        return switch (in) {
            case "path" -> "PATH";
            case "header" -> "HEADER";
            case "body" -> "BODY";
            default -> "QUERY";
        };
    }

    private static String adderName(String tag) {
        StringBuilder sb = new StringBuilder("add");
        boolean upper = true;
        for (char c : tag.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sb.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            } else {
                upper = true;
            }
        }
        return sb.toString();
    }

    private static String quote(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20 || c > 0x7e) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    // ---------------------------------------------------------------- summary

    private static String summarize(List<Cap> caps, Path emitted) {
        Map<String, Integer> perTag = new TreeMap<>();
        List<Cap> withoutScope = new ArrayList<>();
        Map<String, Integer> perScope = new TreeMap<>();
        for (Cap cap : caps) {
            perTag.merge(cap.tag.isEmpty() ? "Untagged" : cap.tag, 1, Integer::sum);
            if (cap.scope == null) {
                withoutScope.add(cap);
            } else {
                perScope.merge(cap.scope, 1, Integer::sum);
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("[capabilities] generated ").append(caps.size()).append(" capabilities into ")
                .append(emitted).append('\n');
        sb.append("[capabilities] ").append(perScope.size()).append(" distinct scopes in use\n");
        sb.append("[capabilities] per tag:\n");
        for (Map.Entry<String, Integer> e : perTag.entrySet()) {
            sb.append(String.format("[capabilities]   %-12s %3d%n", e.getKey(), e.getValue()));
        }
        sb.append("[capabilities] scope given for ").append(caps.size() - withoutScope.size())
                .append(" of ").append(caps.size()).append(" operations; ")
                .append(withoutScope.size()).append(" without a scope\n");
        for (Cap cap : withoutScope) {
            sb.append("[capabilities]   no scope: ").append(cap.method).append(' ').append(cap.path)
                    .append("  (no scope gate on the relay)\n");
        }
        return sb.toString();
    }

    private static void fail(String message) {
        System.err.println("[capabilities] FATAL: " + message);
        System.exit(1);
    }

    private CapabilityGenerator() {
    }
}
