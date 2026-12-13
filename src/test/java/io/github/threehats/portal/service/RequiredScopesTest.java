package io.github.threehats.portal.service;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.Capability;
import io.github.threehats.portal.capability.CapabilityOverlay;
import io.github.threehats.portal.capability.OverlayDocument;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.capability.ParamOverlay;
import io.github.threehats.portal.capability.ParamSource;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.menu.MenuHub;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Keeps {@link KeyRequestPoller#REQUIRED_SCOPES} equal to the scopes that the bot uses.
 *
 * <p>A scope that the bot asks for and never uses gives the key more power than it needs. A
 * scope that the bot uses and does not ask for makes a feature fail with a 403.
 */
class RequiredScopesTest {

    /**
     * Every relay call that the bot sends outside the capability executor, as
     * {@code METHOD path}. A path segment in braces matches any value.
     */
    private static final List<String> HAND_WRITTEN_CALLS = List.of(
            // FoundryCoreClient
            "GET /get", "PUT /update", "POST /increase", "POST /decrease", "POST /roll", "POST /effects",
            "GET /search", "GET /users", "GET /user", "POST /players/prompt", "GET /players/prompt/{promptId}",
            "GET /chat", "POST /chat", "GET /world-info", "GET /measure-distance", "GET /clients",
            "GET /targets", "PUT /targets", "DELETE /targets",
            // FoundryDnd5eClient
            "GET /dnd5e/get-actor-details", "POST /dnd5e/short-rest", "POST /dnd5e/long-rest",
            "POST /dnd5e/ability-save", "POST /dnd5e/ability-check", "POST /dnd5e/death-save",
            "POST /dnd5e/modify-experience",
            // FoundryEncounterClient
            "GET /encounters", "POST /start-encounter", "POST /next-turn",
            "POST /last-turn", "POST /end-encounter",
            // FoundryMediaClient
            "GET /playlists", "POST /playlist/play", "POST /playlist/stop", "POST /playlist/next",
            "GET /macros", "POST /macro/{uuid}/execute", "POST /upload",
            // FoundrySceneClient
            "GET /scene", "POST /switch-scene", "GET /scene/image",
            // SceneFromMap
            "POST /scene",
            // Picker feeds and choice lists
            "GET /tables", "GET /actors/summary", "GET /compendium", "GET /canvas/{documentType}",
            "GET /effects", "GET /effects/list",
            // SseSubscriptionManager
            "GET /rolls/subscribe", "GET /chat/subscribe", "GET /encounters/subscribe",
            "GET /scene/subscribe", "GET /actor/subscribe",
            // Pairing (no scope gate)
            "POST /auth/key-request", "GET /auth/key-request/{code}/status"
    );

    /**
     * Calls that the vendored OpenAPI document does not list. {@code GET /key} has no
     * scope gate: the relay reads it for every key. {@code GET /api/status} is public.
     */
    private static final Map<String, String> CALLS_OUTSIDE_THE_DOCUMENT =
            Map.of("GET /key", "", "GET /api/status", "");

    /**
     * A parameter that makes the relay demand one more scope. {@code x-required-scope} gives
     * only the scope of the operation, thus this list holds the extra ones.
     *
     * @param operation the operation id, or null for any operation
     * @param param     the wire name
     * @param value     the value that needs the scope, or null for any value
     * @param scope     the extra scope
     */
    record Conditional(String operation, String param, String value, String scope) {}

    static final List<Conditional> CONDITIONAL_SCOPES = List.of(
            new Conditional("post_spawn_token", "addToCombat", null, "encounter:manage"),
            new Conditional(null, "placeTemplate", null, "canvas:write"),
            new Conditional("post_create", "entityType", "Macro", "macro:write"));

    @Test
    void requiredScopesEqualTheScopesTheBotUses() {
        OverlayDocument overlay = OverlayLoader.fromClasspath();
        Set<String> used = new TreeSet<>();

        for (Capability capability : GeneratedCapabilities.all()) {
            if (overlay.exclusions().containsKey(capability.id())) continue;
            if (capability.hasScope()) used.add(capability.scope());
        }
        for (String call : HAND_WRITTEN_CALLS) {
            Capability capability = resolve(call);
            if (capability.hasScope()) used.add(capability.scope());
        }
        CALLS_OUTSIDE_THE_DOCUMENT.values().stream().filter(s -> !s.isEmpty()).forEach(used::add);
        conditionalScopes(overlay.entries().values()).values().forEach(used::add);

        Set<String> required = new TreeSet<>(KeyRequestPoller.REQUIRED_SCOPES);
        Set<String> unused = new TreeSet<>(required);
        unused.removeAll(used);
        Set<String> missing = new TreeSet<>(used);
        missing.removeAll(required);
        assertTrue(unused.isEmpty() && missing.isEmpty(),
                "REQUIRED_SCOPES asks for scopes that no call uses: " + unused
                        + ", and does not ask for scopes that a call uses: " + missing);
        assertEquals(required.size(), KeyRequestPoller.REQUIRED_SCOPES.size(), "REQUIRED_SCOPES repeats a scope");
    }

    @Test
    void everyConditionalParamOfTheOverlayHasItsScope() {
        String problem = conditionalProblem(OverlayLoader.fromClasspath().entries().values(),
                KeyRequestPoller.REQUIRED_SCOPES);
        if (problem != null) fail(problem);
    }

    @Test
    void aNewConditionalParamWithoutItsScopeFailsByName() {
        CapabilityOverlay spell = OverlayLoader.fromClasspath().entries().get("post_dnd5e_use_spell");
        Map<String, ParamOverlay> params = new LinkedHashMap<>(spell.params());
        params.put("placeTemplate", ParamOverlay.text("placeTemplate"));
        CapabilityOverlay withTemplate = new CapabilityOverlay(spell.id(), spell.hub(), spell.group(),
                spell.label(), spell.access(), spell.system(), spell.render(), params);

        List<String> required = new ArrayList<>(KeyRequestPoller.REQUIRED_SCOPES);
        required.remove("canvas:write");
        String problem = conditionalProblem(List.of(withTemplate), required);

        assertTrue(problem != null && problem.contains("placeTemplate") && problem.contains("canvas:write"),
                String.valueOf(problem));
    }

    @Test
    void aConstantOtherThanTheConditionalValueNeedsNoScope() {
        CapabilityOverlay create = new CapabilityOverlay("post_create", MenuHub.WORLD,
                "Documents", "Create a scene", AccessLevel.GM, null, null,
                Map.of("entityType", ParamOverlay.constant("entityType", "Scene")));
        assertTrue(conditionalScopes(List.of(create)).isEmpty());

        CapabilityOverlay macro = new CapabilityOverlay("post_create", MenuHub.WORLD,
                "Documents", "Create a document", AccessLevel.GM, null, null,
                Map.of("entityType", ParamOverlay.text("entityType")));
        assertEquals(Map.of("post_create.entityType", "macro:write"), conditionalScopes(List.of(macro)));
    }

    // ----------------------------------------------------------------- helpers

    /** The extra scope of each conditional param in the overlay, keyed by {@code operation.param}. */
    private static Map<String, String> conditionalScopes(Collection<CapabilityOverlay> entries) {
        Map<String, String> found = new LinkedHashMap<>();
        for (CapabilityOverlay entry : entries) {
            for (Conditional rule : CONDITIONAL_SCOPES) {
                if (rule.operation() != null && !rule.operation().equals(entry.id())) continue;
                ParamOverlay param = entry.param(rule.param());
                if (param == null) continue;
                if (rule.value() != null && param.from() == ParamSource.CONST
                        && !rule.value().equals(param.value())) continue;
                found.put(entry.id() + "." + rule.param(), rule.scope());
            }
        }
        return found;
    }

    /** A message that names each conditional param whose scope is not required, or null. */
    private static String conditionalProblem(Collection<CapabilityOverlay> entries, Collection<String> required) {
        List<String> problems = new ArrayList<>();
        conditionalScopes(entries).forEach((param, scope) -> {
            if (!required.contains(scope)) {
                problems.add(param + " needs " + scope);
            }
        });
        return problems.isEmpty() ? null
                : "The overlay sends parameters whose scope is not in REQUIRED_SCOPES: " + String.join(", ", problems);
    }

    /** The generated capability for a {@code METHOD path} call. */
    private static Capability resolve(String call) {
        String method = call.substring(0, call.indexOf(' '));
        String path = call.substring(call.indexOf(' ') + 1);
        for (Capability capability : GeneratedCapabilities.all()) {
            if (capability.method().equals(method) && samePath(capability.pathTemplate(), path)) {
                return capability;
            }
        }
        throw new AssertionError(call + " is not an operation of the vendored OpenAPI document");
    }

    private static boolean samePath(String template, String path) {
        String[] a = template.split("/");
        String[] b = path.split("/");
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            boolean slot = a[i].startsWith("{") || b[i].startsWith("{");
            if (!slot && !a[i].equals(b[i])) return false;
        }
        return true;
    }
}
