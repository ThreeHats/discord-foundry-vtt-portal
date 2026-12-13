package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Proves that the executor builds the right call and never shows a user raw relay text. */
class CapabilityExecutorTest {

    private static final CapabilityRegistry REGISTRY = EngineFixtures.registry();
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "aBcDeFgH12345678";

    /** A key that holds every scope of the generated operations. */
    private static final GrantedScopes EVERY_SCOPE = GrantedScopes.of(GeneratedCapabilities.all().stream()
            .filter(Capability::hasScope).map(Capability::scope).toList());

    private FoundryRelayClient relay;
    private CapabilityExecutor executor;
    private GuildConfig guild;

    @BeforeEach
    void setUp() {
        relay = mock(FoundryRelayClient.class);
        executor = new CapabilityExecutor(relay);
        guild = new GuildConfig();
        guild.guildId = "1";
        guild.relayUrl = "http://relay.test";
    }

    // ---------------------------------------------------------------- helpers

    private CapabilityRequest request(String id, Map<String, String> values) {
        return request(id, values, USER, EVERY_SCOPE);
    }

    @Test
    void aPlayerCannotRunAGmCapabilityByReplayingAComponentId() {
        CapabilityEntry entry = REGISTRY.find("delete_chat");
        assertNotNull(entry, "delete_chat is missing from the overlay");
        assertNotEquals(AccessLevel.PLAYER, entry.overlay().access(),
                "the test needs an entry a player may not run");

        // The menu hides this entry from a player, but Discord sends the component id back
        // from the client, so the executor must refuse it on its own.
        CapabilityException e = failure(CapabilityException.Kind.PERMISSION,
                () -> executor.execute(CapabilityRequest.of(
                        entry, guild, CallerLink.code(USER, 1), GrantedScopes.unknown(), Map.of())));

        assertTrue(e.getMessage().contains("Assistant GM or Game Master"), e.getMessage());
        verifyNoInteractions(relay);
    }

    @Test
    void theRefusalOfABoundKeyNamesTheActionAndTheRepair() {
        // The relay client refuses each call of a guild whose key has a user binding.
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenThrow(RelayException.keyBound(Texts.KEY_BOUND));

        CapabilityException e = failure(CapabilityException.Kind.PERMISSION,
                () -> executor.execute(request("post_roll", Map.of("formula", "1d20"))));

        assertEquals(Texts.keyBound("Roll dice"), e.getMessage());
    }

    private CapabilityRequest request(String id, Map<String, String> values, String userId, GrantedScopes scopes) {
        return request(id, values, userId == null ? null : CallerLink.code(userId, 4), scopes);
    }

    private CapabilityRequest request(String id, Map<String, String> values, CallerLink link, GrantedScopes scopes) {
        CapabilityEntry entry = REGISTRY.find(id);
        assertNotNull(entry, id + " is missing from the overlay");
        return CapabilityRequest.of(entry, guild, link, scopes, values);
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Map<String, Object>> bodyCaptor() {
        return ArgumentCaptor.forClass(Map.class);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Map<String, String>> queryCaptor() {
        return ArgumentCaptor.forClass(Map.class);
    }

    private static CapabilityException failure(CapabilityException.Kind kind, Executable call) {
        CapabilityException e = assertThrows(CapabilityException.class, call::run);
        assertEquals(kind, e.getKind(), "wrong failure kind for message: " + e.getMessage());
        return e;
    }

    private interface Executable {
        void run();
    }

    // ------------------------------------------------------------- happy paths

    @Test
    @DisplayName("a fixed JSON array reaches the relay, and a typed one does not")
    void constCarriesAJsonArray() {
        // The guard that refuses a JSON value protects the reader: no form can collect an
        // array, and a reader must not send one. An overlay author writes a const, thus the
        // value is known before the call. Without this path the whole sheet read of dnd5e
        // could reach no hub, because its "details" input is a list of section names.
        when(relay.get(any(), anyString(), anyMap())).thenReturn(json("{\"data\":{\"stats\":{}}}"));

        executor.execute(request("get_dnd5e_get_actor_details", Map.of(
                "actorUuid", "Actor.abc",
                "details", "[\"only\",\"the\",\"overlay\",\"decides\"]")));

        ArgumentCaptor<Map<String, String>> query = queryCaptor();
        verify(relay).get(any(), anyString(), query.capture());

        assertEquals(
            "[\"stats\",\"abilities\",\"skills\",\"details\",\"conditions\",\"resources\","
                + "\"items\",\"spells\",\"features\"]",
            query.getValue().get("details"),
            "the overlay fixes this value, thus a caller cannot replace it");
        assertEquals("Actor.abc", query.getValue().get("actorUuid"));
        assertEquals(USER, query.getValue().get("userId"));
    }

    @Test
    @DisplayName("the hub chat send escapes the markup of a Discord user")
    void chatSendEscapesTheContentAndTheFlavor() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{}}"));

        executor.execute(request("post_chat", Map.of(
                "content", "<img src=x onerror=alert(1)>",
                "flavor", "<b>Bob's</b>")));

        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        verify(relay).post(any(), anyString(), body.capture(), anyMap());

        assertEquals("&lt;img src=x onerror=alert(1)&gt;", body.getValue().get("content"));
        assertEquals("&lt;b&gt;Bob&#39;s&lt;/b&gt;", body.getValue().get("flavor"));
    }

    @Test
    void escapeHtmlAppliesOnlyToText() {
        assertThrows(IllegalArgumentException.class, () -> new ParamOverlay(
                "count", ParamSource.NUMBER, null, null, null, null, false, true));
    }

    @Test
    @DisplayName("a POST splits values into the body and attaches the userId claim")
    void postSendsBodyWithUserId() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{\"total\":17}}"));

        CapabilityResult result = executor.execute(request("post_dnd5e_skill_check", Map.of(
                "actorUuid", "Actor.abc", "skill", "ath", "advantage", "yes", "bonus", "1d4")));

        ArgumentCaptor<String> path = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        ArgumentCaptor<Map<String, String>> query = queryCaptor();
        verify(relay).post(any(), path.capture(), body.capture(), query.capture());

        assertEquals("/dnd5e/skill-check", path.getValue());
        assertEquals("Actor.abc", body.getValue().get("actorUuid"));
        assertEquals("ath", body.getValue().get("skill"));
        assertEquals(Boolean.TRUE, body.getValue().get("advantage"));
        assertEquals("1d4", body.getValue().get("bonus"));
        assertEquals(Boolean.TRUE, body.getValue().get("createChatMessage"), "the const must reach the relay");
        assertEquals(USER, body.getValue().get("userId"), "the claim that lowers authority must always travel");
        assertFalse(body.getValue().containsKey("disadvantage"), "a blank optional must be left out");
        assertFalse(body.getValue().containsKey("clientId"), "the relay client adds clientId itself");
        assertTrue(query.getValue().isEmpty());

        assertEquals(RenderKind.ROLL, result.render());
        assertFalse(result.isBinary());
        assertEquals(17, result.json().path("total").asInt(), "the data envelope must be unwrapped");
    }

    @Test
    @DisplayName("a GET puts every value in the query string")
    void getSendsQueryString() {
        when(relay.get(any(), anyString(), anyMap())).thenReturn(json("{\"data\":{\"name\":\"Ellie\"}}"));

        CapabilityResult result = executor.execute(request("get_rolls", Map.of("limit", "5")));

        ArgumentCaptor<Map<String, String>> query = queryCaptor();
        verify(relay).get(any(), anyString(), query.capture());
        assertEquals(Map.of("limit", "5", "userId", USER), query.getValue());
        assertEquals("Ellie", result.json().path("name").asText());
    }

    @Test
    @DisplayName("a path placeholder takes its value from the collected inputs")
    void fillsThePathTemplate() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{\"hp\":4}}"));

        Map<String, String> values = new LinkedHashMap<>();
        values.put("actorId", "Actor.abc");
        values.put("delta", "-3");
        executor.execute(request("post_actors_actorId_hp", values, USER, EVERY_SCOPE));

        ArgumentCaptor<String> path = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        verify(relay).post(any(), path.capture(), body.capture(), anyMap());

        assertEquals("/actors/Actor.abc/hp", path.getValue());
        assertEquals(-3L, body.getValue().get("delta"), "a whole number must not travel as -3.0");
        assertEquals(Boolean.TRUE, body.getValue().get("clampToMax"));
    }

    @Test
    @DisplayName("a PATCH sends its values as a JSON body through the PATCH call")
    void patchSendsJsonBody() {
        when(relay.patch(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{\"initiative\":17}}"));

        Map<String, String> values = new LinkedHashMap<>();
        values.put("encounterId", "enc1");
        values.put("combatantId", "cmb1");
        values.put("initiative", "17");
        CapabilityResult result = executor.execute(request(
                "patch_encounters_encounterId_combatants_combatantId_initiative", values, USER, EVERY_SCOPE));

        ArgumentCaptor<String> path = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        verify(relay).patch(any(), path.capture(), body.capture(), anyMap());
        verify(relay, never()).put(any(), anyString(), anyMap(), anyMap());
        verify(relay, never()).delete(any(), anyString(), anyMap(), anyMap());

        assertEquals("/encounters/enc1/combatants/cmb1/initiative", path.getValue());
        assertEquals(17L, body.getValue().get("initiative"));
        assertEquals(USER, body.getValue().get("userId"));
        assertEquals(17, result.json().path("initiative").asInt());
    }

    @Test
    @DisplayName("a multi select sends its picks as a JSON array of strings")
    void multiSelectSendsJsonArray() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{}}"));

        executor.execute(request("post_add_to_encounter",
                Map.of("uuids", "[\"Scene.s1.Token.t1\",\"Scene.s1.Token.t2\"]")));

        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        verify(relay).post(any(), eq("/add-to-encounter"), body.capture(), anyMap());
        JsonNode uuids = assertInstanceOf(JsonNode.class, body.getValue().get("uuids"));
        assertTrue(uuids.isArray());
        assertEquals(2, uuids.size());
        assertEquals("Scene.s1.Token.t2", uuids.get(1).asText());
    }

    @Test
    @DisplayName("one id for a list input goes as an array of one")
    void oneIdFillsAListInput() {
        when(relay.put(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{}}"));

        executor.execute(request("put_targets", Map.of("uuids", "Scene.s1.Token.t1"),
                CallerLink.code(USER, 1), EVERY_SCOPE));

        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        verify(relay).put(any(), eq("/targets"), body.capture(), anyMap());
        JsonNode uuids = assertInstanceOf(JsonNode.class, body.getValue().get("uuids"));
        assertEquals(1, uuids.size());
        assertEquals("Scene.s1.Token.t1", uuids.get(0).asText());
        assertEquals(USER, body.getValue().get("userId"));
    }

    @Test
    @DisplayName("an optional multi select with no pick is a missing value, and nothing is sent")
    void emptyOptionalMultiSelectIsMissing() {
        CapabilityEntry entry = REGISTRY.find("post_add_to_encounter");
        assertNotNull(entry, "post_add_to_encounter is missing from the overlay");
        assertTrue(entry.capability().distinctParams().stream()
                        .noneMatch(p -> p.name().equals("uuids") && p.required()),
                "the test needs a multi select that the document marks as optional");

        failure(CapabilityException.Kind.MISSING_VALUE,
                () -> executor.execute(request("post_add_to_encounter", Map.of("uuids", "[]"))));
        failure(CapabilityException.Kind.MISSING_VALUE,
                () -> executor.execute(request("post_add_to_encounter", Map.of())));
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a path value is percent encoded, so it cannot add a segment of its own")
    void encodesPathValues() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{}"));

        executor.execute(request("post_tables_tableId_roll", Map.of("tableId", "Wild Magic/2?x=1")));

        ArgumentCaptor<String> path = ArgumentCaptor.forClass(String.class);
        verify(relay).post(any(), path.capture(), anyMap(), anyMap());
        assertEquals("/tables/Wild%20Magic%2F2%3Fx%3D1/roll", path.getValue());
    }

    @Test
    @DisplayName("a slash in a path value stays inside one segment")
    void encodesASlashAsOneSegment() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{}"));

        executor.execute(request("post_tables_tableId_roll", Map.of("tableId", "a/b")));

        ArgumentCaptor<String> path = ArgumentCaptor.forClass(String.class);
        verify(relay).post(any(), path.capture(), anyMap(), anyMap());
        assertEquals("/tables/a%2Fb/roll", path.getValue());
    }

    @Test
    @DisplayName("a dot segment as a path value is refused before the call")
    void refusesDotSegments() {
        for (String value : new String[] {".", ".."}) {
            CapabilityException e = failure(CapabilityException.Kind.BAD_VALUE,
                    () -> executor.execute(request("post_tables_tableId_roll", Map.of("tableId", value))));
            assertTrue(e.getMessage().contains("tableId"), e.getMessage());
        }
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("an empty path value is refused before the call")
    void refusesAnEmptyPathValue() {
        for (String value : new String[] {"", "   "}) {
            failure(CapabilityException.Kind.MISSING_VALUE,
                    () -> executor.execute(request("post_tables_tableId_roll", Map.of("tableId", value))));
        }
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a binary capability goes to getRawBytes")
    void binaryCapabilityReadsBytes() {
        byte[] png = {1, 2, 3};
        when(relay.getRawBytes(any(), anyString(), anyMap())).thenReturn(png);

        CapabilityResult result = executor.execute(request("get_sheet", Map.of("uuid", "Actor.abc")));

        ArgumentCaptor<Map<String, String>> query = queryCaptor();
        verify(relay).getRawBytes(any(), anyString(), query.capture());
        assertEquals("png", query.getValue().get("format"));
        assertEquals(USER, query.getValue().get("userId"));
        assertTrue(result.isBinary());
        assertEquals(RenderKind.IMAGE, result.render());
        assertArrayEquals(png, result.bytes());
    }

    @Test
    @DisplayName("a DELETE carries its values in the query string")
    void deleteSendsQueryString() {
        when(relay.delete(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":true}"));

        executor.execute(request("delete_scene", Map.of("sceneId", "Scene.abc")));

        ArgumentCaptor<Map<String, String>> query = queryCaptor();
        verify(relay).delete(any(), anyString(), anyMap(), query.capture());
        assertEquals(Map.of("sceneId", "Scene.abc", "userId", USER), query.getValue());
    }

    @Test
    @DisplayName("an overlay const wins over a value the caller sends")
    void constantWinsOverACollectedValue() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{}"));

        executor.execute(request("post_roll", Map.of("formula", "1d20", "createChatMessage", "false")));

        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        verify(relay).post(any(), anyString(), body.capture(), anyMap());
        assertEquals(Boolean.TRUE, body.getValue().get("createChatMessage"),
                "a caller must not be able to replace a fixed overlay value");
    }

    @Test
    @DisplayName("an answer with no envelope passes through unchanged")
    void unwrapLeavesABareAnswerAlone() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"ended\":true}"));

        CapabilityResult result = executor.execute(request("post_pause", Map.of()));
        assertTrue(result.json().path("ended").asBoolean());
    }

    // ------------------------------------------------------------- refusals

    @Test
    @DisplayName("a missing scope refuses the call and names the scope")
    void refusesAMissingScope() {
        CapabilityException e = failure(CapabilityException.Kind.MISSING_SCOPE,
                () -> executor.execute(request("post_dnd5e_skill_check",
                        Map.of("actorUuid", "Actor.abc", "skill", "ath"), USER, GrantedScopes.of("roll:execute"))));

        assertEquals("The relay key for this server does not grant the `dnd5e:write` scope, so "
                + "**Skill check** cannot run. " + Texts.REPAIR_RELAY, e.getMessage());
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("with no scope list for the key, a GM or destructive call is refused and a player call runs")
    void unknownScopesRefuseGmCalls() {
        for (String id : new String[] {"post_pause", "delete_chat"}) {
            CapabilityException e = failure(CapabilityException.Kind.MISSING_SCOPE,
                    () -> executor.execute(request(id, Map.of(), CallerLink.code(USER, 4), GrantedScopes.unknown())));
            assertTrue(e.getMessage().contains("has not read the scopes"), e.getMessage());
        }
        verifyNoInteractions(relay);

        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{}"));
        executor.execute(request("post_roll", Map.of("formula", "1d20"), CallerLink.code(USER, 1),
                GrantedScopes.unknown()));
        verify(relay).post(any(), anyString(), anyMap(), anyMap());
    }

    @Test
    @DisplayName("a player with no link cannot run a player capability")
    void refusesAnUnlinkedPlayer() {
        CapabilityException e = failure(CapabilityException.Kind.NOT_LINKED,
                () -> executor.execute(request("post_roll", Map.of("formula", "1d20"),
                        (CallerLink) null, GrantedScopes.unknown())));

        assertEquals(Texts.NO_LINK, e.getMessage());
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("no link refuses the player, GM and destructive levels")
    void noLinkRefusesEveryLevel() {
        for (String id : new String[] {"post_roll", "post_pause", "delete_chat"}) {
            failure(CapabilityException.Kind.NOT_LINKED,
                    () -> executor.execute(request(id, Map.of(), (CallerLink) null, GrantedScopes.unknown())));
        }
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a role 2 link does not pass the GM level")
    void aTrustedPlayerIsNotAGm() {
        failure(CapabilityException.Kind.PERMISSION,
                () -> executor.execute(request("post_pause", Map.of(), CallerLink.code(USER, 2),
                        GrantedScopes.unknown())));
        failure(CapabilityException.Kind.PERMISSION,
                () -> executor.execute(request("post_pause", Map.of(), CallerLink.byGm(USER, 2),
                        GrantedScopes.unknown())));
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a code link to role 3 or role 4 passes the GM level and sends its userId")
    void codeLinksToGmRolesPass() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{}"));

        executor.execute(request("post_pause", Map.of(), CallerLink.code(USER, 3), EVERY_SCOPE));
        executor.execute(request("post_pause", Map.of(), CallerLink.code(USER, 4), EVERY_SCOPE));

        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        ArgumentCaptor<Map<String, String>> query = queryCaptor();
        verify(relay, times(2)).post(any(), anyString(), body.capture(), query.capture());
        for (int i = 0; i < 2; i++) {
            assertEquals(USER, userIdOf(body.getAllValues().get(i), query.getAllValues().get(i)));
        }
    }

    @Test
    @DisplayName("a GM link whose user now has role 4 refuses the player and GM levels")
    void aGmLinkToAPromotedUserRefuses() {
        CallerLink promoted = CallerLink.byGm(USER, 4);
        CapabilityException e = failure(CapabilityException.Kind.NOT_LINKED,
                () -> executor.execute(request("post_roll", Map.of("formula", "1d20"), promoted,
                        GrantedScopes.unknown())));
        failure(CapabilityException.Kind.NOT_LINKED,
                () -> executor.execute(request("post_pause", Map.of(), promoted, GrantedScopes.unknown())));

        assertTrue(e.getMessage().contains("/link"), e.getMessage());
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a GM link with an unknown role refuses and asks for a retry, not a new link")
    void aGmLinkWithAnUnknownRoleRefuses() {
        CapabilityException e = failure(CapabilityException.Kind.NOT_LINKED,
                () -> executor.execute(request("post_roll", Map.of("formula", "1d20"),
                        CallerLink.roleUnknown(USER, false), GrantedScopes.unknown())));

        assertTrue(e.getMessage().contains("Try again"), e.getMessage());
        assertFalse(e.getMessage().contains("/link"), e.getMessage());
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a code link with an unknown role runs a player call as its user, and a GM call asks for a retry")
    void aCodeLinkWithAnUnknownRoleHasThePlayerLevel() {
        CallerLink link = CallerLink.roleUnknown(USER, true);
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{}"));

        executor.execute(request("post_roll", Map.of("formula", "1d20"), link, EVERY_SCOPE));

        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        ArgumentCaptor<Map<String, String>> query = queryCaptor();
        verify(relay).post(any(), anyString(), body.capture(), query.capture());
        assertEquals(USER, userIdOf(body.getValue(), query.getValue()));

        CapabilityException e = failure(CapabilityException.Kind.PERMISSION,
                () -> executor.execute(request("post_pause", Map.of(), link, EVERY_SCOPE)));
        assertTrue(e.getMessage().contains("Try again"), e.getMessage());
        assertFalse(e.getMessage().contains("/link"), e.getMessage());
        verify(relay, times(1)).post(any(), anyString(), any(), any());
    }

    private static Object userIdOf(Map<String, Object> body, Map<String, String> query) {
        return body.containsKey("userId") ? body.get("userId") : query.get("userId");
    }

    @Test
    @DisplayName("a value that is not a number is rejected by name")
    void rejectsABadNumber() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("actorId", "Actor.abc");
        values.put("delta", "a lot");

        CapabilityException e = failure(CapabilityException.Kind.BAD_VALUE,
                () -> executor.execute(request("post_actors_actorId_hp", values)));

        assertEquals("**HP change** must be a number. You gave `a lot`.", e.getMessage());
        assertTrue(e.isUserInput());
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a value that is not yes or no is rejected by name")
    void rejectsABadBoolean() {
        CapabilityException e = failure(CapabilityException.Kind.BAD_VALUE,
                () -> executor.execute(request("post_dnd5e_skill_check",
                        Map.of("actorUuid", "Actor.abc", "skill", "ath", "advantage", "maybe"))));

        assertEquals("**Advantage** must be yes or no. You gave `maybe`.", e.getMessage());
    }

    @Test
    @DisplayName("a whole-number field rejects a fraction by name")
    void rejectsABadInteger() {
        Capability capability = new Capability("t_int", "POST", "/t", "Test", "",
                java.util.List.of(new ParamSpec("count", ParamType.INTEGER, true, In.BODY, "")),
                false, null);
        CapabilityOverlay overlay = new CapabilityOverlay("t_int", MenuHub.WORLD, "Test", "Count things",
                AccessLevel.GM, null, RenderKind.STATUS, Map.of("count", ParamOverlay.text("count")));

        CapabilityException e = failure(CapabilityException.Kind.BAD_VALUE,
                () -> executor.execute(new CapabilityRequest(capability, overlay, guild, CallerLink.code(USER, 4),
                        EVERY_SCOPE, Map.of("count", "2.5"))));

        assertEquals("**Count** must be a whole number. You gave `2.5`.", e.getMessage());
    }

    private CapabilityRequest coinRequest(boolean required, Map<String, String> values) {
        Capability capability = new Capability("t_coins", "POST", "/t", "Test", "",
                java.util.List.of(new ParamSpec("currency", ParamType.OBJECT, required, In.BODY, "")),
                false, null);
        ParamOverlay currency = new ParamOverlay("currency", ParamSource.OBJECT, "Currency", null, null, null,
                false, false, java.util.List.of(
                        new ParamOverlay.ObjectKey("pp", "Platinum", 0.0, null),
                        new ParamOverlay.ObjectKey("gp", "Gold", 0.0, 100.0),
                        new ParamOverlay.ObjectKey("cp", "Copper", null, null)));
        CapabilityOverlay overlay = new CapabilityOverlay("t_coins", MenuHub.SHEET, "Test", "Send coins",
                AccessLevel.PLAYER, null, RenderKind.STATUS, Map.of("currency", currency));
        return new CapabilityRequest(capability, overlay, guild, CallerLink.code(USER, 1), EVERY_SCOPE, values);
    }

    private Map<String, Object> sentBody() {
        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        verify(relay).post(any(), anyString(), body.capture(), anyMap());
        return body.getValue();
    }

    @Test
    @DisplayName("an object source sends every key the user filled, as numbers")
    void objectSourceSendsTheFullObject() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{}}"));

        executor.execute(coinRequest(true, Map.of(
                "currency.pp", "1", "currency.gp", " 20 ", "currency.cp", "2.5")));

        assertEquals("{\"pp\":1,\"gp\":20,\"cp\":2.5}", sentBody().get("currency").toString());
    }

    @Test
    @DisplayName("an object source leaves an empty key out")
    void objectSourceLeavesAnEmptyKeyOut() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{}}"));

        executor.execute(coinRequest(true, Map.of("currency.gp", "7", "currency.cp", " ",
                "currency", "{\"pp\":999}")));

        assertEquals("{\"gp\":7}", sentBody().get("currency").toString(),
                "a value under the name of the object itself must not reach the relay");
    }

    @Test
    @DisplayName("an empty object stops a required call and is left out of an optional one")
    void objectSourceWithNoKey() {
        CapabilityException e = failure(CapabilityException.Kind.MISSING_VALUE,
                () -> executor.execute(coinRequest(true, Map.of("currency.pp", ""))));
        assertTrue(e.getMessage().contains("**Currency**"), e.getMessage());
        verifyNoInteractions(relay);

        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{}}"));
        executor.execute(coinRequest(false, Map.of()));
        assertFalse(sentBody().containsKey("currency"));
    }

    @Test
    @DisplayName("an object source refuses a key that is not a number or is out of its limits")
    void objectSourceRefusesABadKey() {
        CapabilityException text = failure(CapabilityException.Kind.BAD_VALUE,
                () -> executor.execute(coinRequest(true, Map.of("currency.gp", "lots"))));
        assertEquals("**Gold** must be a number. You gave `lots`.", text.getMessage());

        CapabilityException low = failure(CapabilityException.Kind.BAD_VALUE,
                () -> executor.execute(coinRequest(true, Map.of("currency.pp", "-1"))));
        assertEquals("**Platinum** must be 0 or more. You gave `-1`.", low.getMessage());

        CapabilityException high = failure(CapabilityException.Kind.BAD_VALUE,
                () -> executor.execute(coinRequest(true, Map.of("currency.gp", "101"))));
        assertEquals("**Gold** must be 100 or less. You gave `101`.", high.getMessage());
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("Send currency builds the currency object from the denominations that the user filled")
    void transferCurrencyBuildsTheCurrencyObject() {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(json("{\"data\":{}}"));

        executor.execute(request("post_dnd5e_transfer_currency", Map.of(
                "sourceActorUuid", "Actor.mine", "targetActorUuid", "Actor.friend",
                "currency.gp", "12", "currency.sp", "", "currency.cp", "30")));

        ArgumentCaptor<String> path = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, Object>> body = bodyCaptor();
        verify(relay).post(any(), path.capture(), body.capture(), anyMap());
        assertEquals("/dnd5e/transfer-currency", path.getValue());
        assertEquals("Actor.mine", body.getValue().get("sourceActorUuid"));
        assertEquals("Actor.friend", body.getValue().get("targetActorUuid"));
        assertEquals("{\"gp\":12,\"cp\":30}", body.getValue().get("currency").toString(),
                "an empty denomination must be left out of the object");

        CapabilityException negative = failure(CapabilityException.Kind.BAD_VALUE,
                () -> executor.execute(request("post_dnd5e_transfer_currency", Map.of(
                        "sourceActorUuid", "Actor.mine", "targetActorUuid", "Actor.friend",
                        "currency.pp", "-1"))));
        assertEquals("**Platinum (pp)** must be 0 or more. You gave `-1`.", negative.getMessage());
    }

    @Test
    @DisplayName("every boolean word a user might type is understood")
    void understandsBooleanWords() {
        for (String yes : java.util.List.of("true", "TRUE", "yes", "Y", "1", "on")) {
            assertEquals(Boolean.TRUE, CapabilityExecutor.coerce(yes, ParamType.BOOLEAN, "Flag"));
        }
        for (String no : java.util.List.of("false", "No", "n", "0", "OFF")) {
            assertEquals(Boolean.FALSE, CapabilityExecutor.coerce(no, ParamType.BOOLEAN, "Flag"));
        }
    }

    @Test
    @DisplayName("a missing required value is rejected by name")
    void rejectsAMissingRequiredValue() {
        CapabilityException e = failure(CapabilityException.Kind.MISSING_VALUE,
                () -> executor.execute(request("post_roll", Map.of())));

        assertEquals("**Formula** is required for **Roll dice**, and no value arrived. "
                + "Open the form again and fill it in.", e.getMessage());
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a missing path value is rejected by name")
    void rejectsAMissingPathValue() {
        CapabilityException e = failure(CapabilityException.Kind.MISSING_VALUE,
                () -> executor.execute(request("post_actors_actorId_hp", Map.of("delta", "-3"))));

        assertTrue(e.getMessage().contains("Actor"), e.getMessage());
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a method the relay client cannot send is refused, not attempted")
    void refusesAnUnsupportedMethod() {
        Capability capability = new Capability("t_head", "HEAD", "/t", "Test", "",
                java.util.List.of(), false, null);
        CapabilityOverlay overlay = new CapabilityOverlay("t_head", MenuHub.WORLD, "Test", "Check a thing",
                AccessLevel.GM, null, RenderKind.STATUS, Map.of());

        CapabilityException e = failure(CapabilityException.Kind.UNSUPPORTED,
                () -> executor.execute(new CapabilityRequest(capability, overlay, guild, CallerLink.code(USER, 4),
                        EVERY_SCOPE, Map.of())));

        assertEquals("**Check a thing** uses the HTTP HEAD method. The bot cannot send that method yet.",
                e.getMessage());
        assertFalse(CapabilityExecutor.canSend(capability));
        verifyNoInteractions(relay);
    }

    @Test
    @DisplayName("a number field accepts only digits, a sign and a fraction")
    void aNumberFieldRefusesWhatOnlyJavaReadsAsANumber() {
        for (String text : new String[] {"5d", "0x1p4", "1e12", "5f", "NaN", "Infinity", ".", "-.", "1.2.3", "1,5"}) {
            CapabilityException e = failure(CapabilityException.Kind.BAD_VALUE,
                    () -> executor.execute(request("post_actors_actorId_hp",
                            Map.of("actorId", "abc", "delta", text))));
            assertEquals("**HP change** must be a number. You gave `" + text + "`.", e.getMessage());
        }
        verifyNoInteractions(relay);

        assertEquals(5L, CapabilityExecutor.coerce("+5", ParamType.NUMBER, "HP change"));
        assertEquals(-3L, CapabilityExecutor.coerce("-3", ParamType.NUMBER, "HP change"));
        assertEquals(2.5, CapabilityExecutor.coerce("2.5", ParamType.NUMBER, "HP change"));
    }

    @Test
    void aNumberFieldRefusesANumberThatADoubleCannotHold() {
        // 9007199254740993 would go out as 9007199254740992, and the second one as 1.0E20.
        for (String text : new String[] {"9007199254740993", "-9007199254740992", "99999999999999999999"}) {
            CapabilityException e = assertThrows(CapabilityException.class,
                    () -> CapabilityExecutor.coerce(text, ParamType.NUMBER, "HP change"));
            assertEquals("**HP change** is too large. You gave `" + text + "`.", e.getMessage());
        }
        assertEquals(9007199254740991L, CapabilityExecutor.coerce("9007199254740991", ParamType.NUMBER, "HP change"));
    }

    @Test
    void aNumberFieldAcceptsANumberWithNoDigitOnOneSideOfThePoint() {
        // A GM types .5 for a volume of 0 to 1.
        assertEquals(0.5, CapabilityExecutor.coerce(".5", ParamType.NUMBER, "Volume, 0 to 1"));
        assertEquals(-0.25, CapabilityExecutor.coerce("-.25", ParamType.NUMBER, "Volume, 0 to 1"));
        assertEquals(5L, CapabilityExecutor.coerce("5.", ParamType.NUMBER, "Volume, 0 to 1"));
    }

    @Test
    @DisplayName("a coin field of Send currency refuses a fraction")
    void aCoinFieldRefusesAFraction() {
        CapabilityException e = failure(CapabilityException.Kind.BAD_VALUE,
                () -> executor.execute(request("post_dnd5e_transfer_currency", Map.of(
                        "sourceActorUuid", "Actor.a", "targetActorUuid", "Actor.b",
                        ParamPlan.objectField("currency", "gp"), "0.5"))));

        assertEquals("**Gold (gp)** must be a whole number. You gave `0.5`.", e.getMessage());
        verifyNoInteractions(relay);
    }

    // ---------------------------------------------------------- relay failures

    @Test
    @DisplayName("a relay status becomes a sentence the user can act on")
    void mapsRelayStatusesOntoReadableMessages() {
        assertEquals("The bot could not reach the relay. Check that the relay runs and that the "
                        + "Foundry world is connected.",
                translated(0));
        assertEquals("The relay refused the API key for this server. " + Texts.REPAIR_RELAY,
                translated(401));
        assertEquals("Foundry refused **Roll dice**.\n> raw relay text", translated(403));
        assertEquals("**Roll dice** found nothing to act on. The Foundry world may be offline, "
                        + "or the target no longer exists.",
                translated(404));
        assertEquals("The relay is rate limited. Wait a moment, then run **Roll dice** again.",
                translated(429));
        assertEquals("The relay failed while it ran **Roll dice**. Try again, and tell the GM if "
                        + "the failure repeats.",
                translated(500));
        assertEquals("**Roll dice** took too long. The Foundry world may be busy or offline. Try again.",
                translated(504));
        assertEquals("**Roll dice** did not run.\n> raw relay text", translated(400));
        assertEquals("**Roll dice** does not match the current state of the world. Open the panel "
                        + "again and try once more.",
                translated(409));
        assertEquals("**Roll dice** failed. The relay answered with status 418.", translated(418));
    }

    @Test
    @DisplayName("only the module text for an unknown user sends the reader to /link")
    void onlyTheUnknownUserTextSendsTheReaderToLink() {
        assertEquals(CapabilityException.Kind.NOT_LINKED, CapabilityExecutor.translate(
                new RelayException("User not found: aBcDeFgH12345678", 400, true), "Roll dice").getKind());
        assertEquals(CapabilityException.Kind.NOT_LINKED, CapabilityExecutor.translate(
                new RelayException("User not found", 400, true), "Roll dice").getKind());

        // The module puts the typed name in its text, thus a name can hold the same words.
        CapabilityException item = CapabilityExecutor.translate(
                new RelayException("Item not found: Volcano user guide", 400, true), "Remove an item");
        assertEquals(CapabilityException.Kind.BAD_VALUE, item.getKind());
        assertEquals("**Remove an item** did not run.\n> Item not found: Volcano user guide", item.getMessage());
        assertEquals(CapabilityException.Kind.BAD_VALUE, CapabilityExecutor.translate(
                new RelayException("Actor not found: User not found: x", 400, true), "Roll dice").getKind());
    }

    @Test
    @DisplayName("a 429 for a monthly limit does not tell the reader to wait a moment")
    void aMonthlyLimitNamesTheRelayOwner() {
        for (String text : new String[] {"Scoped key monthly request limit exceeded",
                "Monthly API request limit reached"}) {
            CapabilityException e = CapabilityExecutor.translate(new RelayException(text, 429, true), "Roll dice");
            assertEquals(CapabilityException.Kind.RATE_LIMITED, e.getKind());
            // The second text is the limit of the account, thus the text must not name only the key.
            assertEquals("The relay key or the relay account of this server reached its monthly request limit, "
                    + "thus **Roll dice** cannot run. The limit starts again next month. "
                    + "The owner of the relay account can raise it.",
                    e.getMessage());
        }
        assertEquals("The relay is rate limited. Wait a moment, then run **Roll dice** again.",
                CapabilityExecutor.translate(new RelayException("Per-minute request limit of this API key "
                        + "reached (60 requests each minute). Try again in 12 s.", 429, true), "Roll dice")
                        .getMessage());
    }

    @Test
    @DisplayName("an answer that is too large has its own sentence")
    void anAnswerThatIsTooLargeHasItsOwnSentence() {
        CapabilityException e = CapabilityExecutor.translate(
                RelayException.answerTooLarge(200, 1000), "Download a file");
        assertEquals(CapabilityException.Kind.RELAY_ERROR, e.getKind());
        assertEquals("The answer of the relay for **Download a file** is too large for the bot. If the "
                + "action changes the world, it can have run: look in Foundry before you run it again.",
                e.getMessage());
    }

    @Test
    void aReadWhoseAnswerIsTooLargeAsksForASmallerRequest() {
        when(relay.get(any(), anyString(), anyMap())).thenThrow(RelayException.answerTooLarge(200, 1000));

        CapabilityException e = failure(CapabilityException.Kind.RELAY_ERROR,
                () -> executor.execute(request("get_chat_export", Map.of())));

        // A read changed nothing, thus the text must not send the reader to Foundry.
        assertTrue(e.getMessage().endsWith("is larger than the bot can read. "
                + "Ask for less: set a shorter time range, or choose a smaller file."), e.getMessage());
    }

    @Test
    @DisplayName("a 2xx answer that the bot cannot read does not read as a relay that is down")
    void anUnreadableAnswerSaysThatTheActionMayHaveRun() {
        CapabilityException e = CapabilityExecutor.translate(
                RelayException.unreadableAnswer(200, new IOException("Unexpected character '<'")), "Add an item");
        assertEquals(CapabilityException.Kind.RELAY_ERROR, e.getKind());
        assertEquals("The relay gave an answer for **Add an item** that the bot cannot read. The action "
                + "may have run: look in Foundry before you run it again.", e.getMessage());
    }

    @Test
    @DisplayName("a relay failure never shows the raw response body")
    void neverEchoesRelayText() {
        String leak = "TypeError at /srv/relay/handlers/roll.ts:412 for world foundry-secret";
        when(relay.post(any(), anyString(), anyMap(), anyMap()))
                .thenThrow(new RelayException(leak, 500));

        CapabilityException e = failure(CapabilityException.Kind.RELAY_ERROR,
                () -> executor.execute(request("post_roll", Map.of("formula", "1d20"))));

        assertFalse(e.getMessage().contains(leak));
        assertFalse(e.getMessage().contains("relay.ts"));
        assertTrue(e.isRetryable());
        assertEquals(leak, e.getCause().getMessage(), "the raw text stays on the cause, for the log");
    }

    @Test
    @DisplayName("each mapped kind says whether a retry or another answer can help")
    void kindsCarryTheRightAdvice() {
        assertEquals(CapabilityException.Kind.PERMISSION,
                CapabilityExecutor.translate(new RelayException("x", 403), "Roll dice").getKind());
        assertEquals(CapabilityException.Kind.NOT_FOUND,
                CapabilityExecutor.translate(new RelayException("x", 404), "Roll dice").getKind());
        assertEquals(CapabilityException.Kind.RATE_LIMITED,
                CapabilityExecutor.translate(new RelayException("x", 429), "Roll dice").getKind());
        assertEquals(CapabilityException.Kind.UNREACHABLE,
                CapabilityExecutor.translate(new RelayException("x"), "Roll dice").getKind());
        assertTrue(CapabilityExecutor.translate(new RelayException("x", 429), "Roll dice").isRetryable());
        assertFalse(CapabilityExecutor.translate(new RelayException("x", 403), "Roll dice").isRetryable());
    }

    @Test
    @DisplayName("the relay reason reaches the reader instead of a generic sentence")
    void surfacesTheRelayReason() {
        // The module writes a sentence for a person. Hiding it forced the reader to open the
        // relay log to learn why an action failed.
        RelayException refused = new RelayException(
                "User 'Nick' must be a GM to advance encounter turns", 400, true);
        assertEquals("**Next turn** did not run.\n> User 'Nick' must be a GM to advance encounter turns",
                CapabilityExecutor.translate(refused, "Next turn").getMessage());

        // A missing key scope is not a Foundry permission problem, and the fix differs.
        RelayException scope = new RelayException("API key lacks required scope: player:interact", 403, true);
        CapabilityException mapped = CapabilityExecutor.translate(scope, "Show an image");
        assertEquals(CapabilityException.Kind.MISSING_SCOPE, mapped.getKind());
        assertTrue(mapped.getMessage().contains("player:interact"), mapped.getMessage());

        // A JSON or HTML body is not a sentence, so it stays out of the reply.
        RelayException dump = new RelayException("{\"stack\":\"TypeError at roll.ts:412\"}", 400, true);
        assertEquals("The relay rejected **Roll dice**. Check the values you gave, then try again.",
                CapabilityExecutor.translate(dump, "Roll dice").getMessage());
    }

    private static String translated(int status) {
        return CapabilityExecutor.translate(new RelayException("raw relay text", status, true), "Roll dice")
                .getMessage();
    }
}
