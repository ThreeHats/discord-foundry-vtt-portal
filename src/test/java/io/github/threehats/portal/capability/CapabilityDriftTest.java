package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Guards the capability registry against silent drift.
 *
 * <p>The registry is generated from the relay's OpenAPI document. When the relay
 * gains an endpoint, the generated list grows on its own, and nothing else notices.
 * This test is what notices: every generated capability must either have an entry
 * in the hand-maintained overlay or sit on the exclusion list, and a capability on
 * neither list fails the build by name.
 *
 * <p>{@link #driftDetectionNamesAnUncoveredEndpoint()} checks the comparison
 * against a synthetic gap on every build.
 *
 * <p>Expected resource locations, either of which the classpath serves:
 * <ul>
 *   <li>{@code src/main/resources/capabilities/overlay.json}</li>
 *   <li>{@code src/main/resources/capabilities/capability-exclusions.json}</li>
 * </ul>
 */
class CapabilityDriftTest {

    private static final String OVERLAY_RESOURCE = "capabilities/overlay.json";
    private static final String EXCLUSIONS_RESOURCE = "capabilities/capability-exclusions.json";

    /**
     * The operations the relay registers without a scope: three unauthenticated
     * key-request endpoints, {@code GET /key}, {@code DELETE /key}, and two whose handler checks
     * permission itself. Kept as a ceiling rather than a name list, so the test
     * does not need editing when the relay renames one, but does fire when a whole
     * group loses its gate.
     */
    private static final int MAX_OPERATIONS_WITHOUT_SCOPE = 7;

    /** Operations that answer with bytes: the two scene images, the sheet, the download. */
    private static final int EXPECTED_BINARY_OPERATIONS = 4;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ------------------------------------------------------------------ shape

    @Test
    @DisplayName("the generated registry is well formed")
    void generatedRegistryIsWellFormed() {
        List<Capability> all = GeneratedCapabilities.all();
        assertFalse(all.isEmpty(), "the generator emitted no capabilities");
        assertEquals(GeneratedCapabilities.OPERATION_COUNT, all.size(),
                "OPERATION_COUNT disagrees with the emitted list");

        Set<String> ids = new LinkedHashSet<>();
        for (Capability c : all) {
            assertTrue(ids.add(c.id()), "duplicate operationId: " + c.id());
            assertTrue(c.pathTemplate().startsWith("/"), c.id() + " has a relative path");
            assertEquals(c.method(), c.method().toUpperCase(java.util.Locale.ROOT),
                    c.id() + " has a lower-case method");
            assertFalse(c.tag().isEmpty(), c.id() + " carries no tag, so no hub can host it");
            assertNotNull(GeneratedCapabilities.byId(c.id()), c.id() + " is missing from the id index");
            for (ParamSpec p : c.params()) {
                assertFalse(p.name().isEmpty(), c.id() + " has an unnamed parameter");
            }
            for (ParamSpec p : c.paramsIn(In.PATH)) {
                assertTrue(c.pathTemplate().contains("{" + p.name() + "}"),
                        c.id() + " declares path parameter " + p.name()
                                + " that its template " + c.pathTemplate() + " has no slot for");
            }
        }

        long binary = all.stream().filter(Capability::binaryResponse).count();
        assertEquals(EXPECTED_BINARY_OPERATIONS, binary,
                "the binary-response list drifted; a JSON renderer would be handed raw bytes");
    }

    @Test
    @DisplayName("the spec gives a scope for all but the ungated operations")
    void scopesAreDerivedForNearlyEveryOperation() {
        List<String> unscoped = GeneratedCapabilities.all().stream()
                .filter(c -> !c.hasScope())
                .map(Capability::signature)
                .toList();
        assertTrue(unscoped.size() <= MAX_OPERATIONS_WITHOUT_SCOPE,
                "more operations have no scope than expected. The relay dropped a gate, or the "
                        + "pinned spec has no x-required-scope for them. Check the relay route groups, "
                        + "then pin the spec again with scripts/fetch-relay-spec.sh:\n  "
                        + String.join("\n  ", unscoped));

        for (Capability c : GeneratedCapabilities.all()) {
            if ("Dnd5e".equals(c.tag())) {
                assertTrue(c.hasScope() && c.scope().startsWith("dnd5e:"),
                        c.id() + " should carry a dnd5e scope, got " + c.scope());
            }
        }
        assertTrue(GeneratedCapabilities.all().stream()
                        .anyMatch(c -> "dnd5e:read".equals(c.scope())),
                "no operation has dnd5e:read. Check that the relay docgen still writes the scope "
                        + "from Dnd5eScopeForPath, then pin the spec again");
    }

    // ------------------------------------------------------------------ drift

    @Test
    @DisplayName("every capability has an overlay entry or an exclusion")
    void everyCapabilityIsCoveredByTheOverlayOrTheExclusionList() throws IOException {
        Set<String> overlay = readIds(OVERLAY_RESOURCE);
        Set<String> exclusions = readIds(EXCLUSIONS_RESOURCE);

        Assumptions.assumeTrue(overlay != null || exclusions != null,
                "no " + OVERLAY_RESOURCE + " and no " + EXCLUSIONS_RESOURCE + " on the classpath. "
                        + GeneratedCapabilities.all().size() + " generated capabilities are unreviewed. "
                        + "Add one of those files. This test then fails by name for every endpoint that "
                        + "has neither an overlay entry nor an exclusion.");

        Set<String> covered = new LinkedHashSet<>();
        if (overlay != null) {
            covered.addAll(overlay);
        }
        if (exclusions != null) {
            covered.addAll(exclusions);
        }

        List<String> uncovered = uncovered(GeneratedCapabilities.all(), covered);

        if (!uncovered.isEmpty()) {
            fail(driftMessage(uncovered));
        }
    }

    @Test
    @DisplayName("the overlay and the exclusion list name only real capabilities")
    void overlayAndExclusionsNameOnlyRealCapabilities() throws IOException {
        Set<String> overlay = readIds(OVERLAY_RESOURCE);
        Set<String> exclusions = readIds(EXCLUSIONS_RESOURCE);
        Assumptions.assumeTrue(overlay != null || exclusions != null,
                "no " + OVERLAY_RESOURCE + " and no " + EXCLUSIONS_RESOURCE + " on the classpath, thus "
                        + "no id to check. Add one of those files.");

        Set<String> known = new LinkedHashSet<>();
        GeneratedCapabilities.all().forEach(c -> known.add(c.id()));

        Set<String> stale = new TreeSet<>();
        if (overlay != null) {
            overlay.stream().filter(id -> !known.contains(id)).forEach(stale::add);
        }
        if (exclusions != null) {
            exclusions.stream().filter(id -> !known.contains(id)).forEach(stale::add);
        }
        assertTrue(stale.isEmpty(),
                "these ids are listed but no relay operation has them any more. The relay probably "
                        + "renamed or removed the endpoint:\n  " + String.join("\n  ", stale));
    }

    @Test
    @DisplayName("no id is in both files, and each exclusion gives a reason")
    void noIdIsInBothFiles() throws IOException {
        Set<String> overlay = readIds(OVERLAY_RESOURCE);
        assertNotNull(overlay, OVERLAY_RESOURCE + " is missing");
        JsonNode exclusions;
        try (InputStream in = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(EXCLUSIONS_RESOURCE)) {
            assertNotNull(in, EXCLUSIONS_RESOURCE + " is missing");
            exclusions = MAPPER.readTree(in).path("exclusions");
        }
        Set<String> both = new TreeSet<>();
        for (Map.Entry<String, JsonNode> entry : exclusions.properties()) {
            assertFalse(entry.getValue().asText().isBlank(), entry.getKey() + " has no reason");
            if (overlay.contains(entry.getKey())) {
                both.add(entry.getKey());
            }
        }
        assertTrue(both.isEmpty(), "these ids are in the overlay and on the exclusion list. Keep each "
                + "in one file:\n  " + String.join("\n  ", both));
    }

    @Test
    @DisplayName("every overlay entry declares userId")
    void everyOverlayEntryDeclaresUserId() throws IOException {
        Set<String> overlay = readIds(OVERLAY_RESOURCE);
        assertNotNull(overlay, OVERLAY_RESOURCE + " is missing");

        // The relay reads only the parameters that a route declares. For a route with no
        // userId parameter it drops the claim of the bot, and the module then runs the call
        // with GM authority.
        List<String> missing = withoutUserId(overlay);
        assertTrue(missing.isEmpty(), "these overlay entries declare no userId parameter, thus the "
                + "relay drops the claim and a player runs them as a GM. Move each one to "
                + EXCLUSIONS_RESOURCE + ":\n  " + String.join("\n  ", missing));
    }

    @Test
    @DisplayName("the userId check names an operation that declares none")
    void theUserIdCheckNamesAnOperationThatDeclaresNone() {
        assertEquals(List.of("get_clients"), withoutUserId(new LinkedHashSet<>(List.of("post_roll", "get_clients"))));
    }

    @Test
    @DisplayName("drift detection names an uncovered endpoint")
    void driftDetectionNamesAnUncoveredEndpoint() {
        List<Capability> all = GeneratedCapabilities.all();
        Capability newcomer = all.get(all.size() - 1);

        Set<String> covered = new LinkedHashSet<>();
        all.forEach(c -> covered.add(c.id()));
        covered.remove(newcomer.id());

        List<String> uncovered = uncovered(all, covered);
        assertEquals(List.of(newcomer.id()), uncovered,
                "the coverage comparison missed a capability that no list covers");

        String message = driftMessage(uncovered);
        assertTrue(message.contains(newcomer.id()), "the failure message must name the operationId");
        assertTrue(message.contains(newcomer.signature()),
                "the failure message must name the method and path");
    }

    // ----------------------------------------------------------------- helpers

    /** Ids of capabilities that neither list covers, in registry order. */
    private static List<String> uncovered(List<Capability> all, Set<String> covered) {
        List<String> missing = new ArrayList<>();
        for (Capability c : all) {
            if (!covered.contains(c.id())) {
                missing.add(c.id());
            }
        }
        return missing;
    }

    /** The ids whose operation declares no {@code userId} parameter, in the given order. */
    private static List<String> withoutUserId(Set<String> ids) {
        List<String> missing = new ArrayList<>();
        for (String id : ids) {
            Capability c = GeneratedCapabilities.byId(id);
            if (c != null && c.param(ParamPlan.USER_ID) == null) {
                missing.add(id);
            }
        }
        return missing;
    }

    private static String driftMessage(List<String> uncoveredIds) {
        StringBuilder sb = new StringBuilder();
        sb.append(uncoveredIds.size())
                .append(" relay endpoint(s) reach no hub command. Add an overlay entry to ")
                .append(OVERLAY_RESOURCE).append(", or list the id in ").append(EXCLUSIONS_RESOURCE)
                .append(" with a reason:\n");
        for (String id : uncoveredIds) {
            Capability c = GeneratedCapabilities.byId(id);
            sb.append("  ").append(id).append("  ").append(c == null ? "" : c.signature())
                    .append(c == null ? "" : "  [" + c.tag() + "] " + c.summary()).append('\n');
        }
        return sb.toString();
    }

    /**
     * Reads capability ids out of an overlay or exclusion resource.
     *
     * <p>Accepts an array of ids, an array of objects with an {@code id}, an object
     * keyed by id, or either of those under a {@code capabilities} or {@code exclusions}
     * key, so the overlay workstream is free to pick a shape.
     *
     * @return the ids, or null when the resource is absent
     */
    private static Set<String> readIds(String resource) throws IOException {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            JsonNode root = MAPPER.readTree(in);
            for (String wrapper : List.of("capabilities", "exclusions", "entries")) {
                if (root.isObject() && root.has(wrapper)) {
                    root = root.get(wrapper);
                    break;
                }
            }
            Set<String> ids = new LinkedHashSet<>();
            if (root.isArray()) {
                for (JsonNode node : root) {
                    if (node.isTextual()) {
                        ids.add(node.asText());
                    } else if (node.isObject() && node.has("id")) {
                        ids.add(node.get("id").asText());
                    }
                }
            } else if (root.isObject()) {
                for (Map.Entry<String, JsonNode> field : root.properties()) {
                    ids.add(field.getKey());
                }
            }
            return ids;
        }
    }
}
