package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that a status card does not say "Done." when the relay names a failure. */
class StatusRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static MessageEmbed render(String answer) {
        try {
            JsonNode node = MAPPER.readTree(answer);
            return StatusRenderer.render(node, "Target tokens").embeds().get(0);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void anAnswerWithNoFailureSaysDone() {
        MessageEmbed embed = render("{\"data\":{\"targeted\":[\"Scene.s.Token.a\"],\"failed\":[]}}");

        assertEquals(EmbedFactory.COLOR_SUCCESS, embed.getColor());
        assertEquals("Done.", embed.getDescription());
    }

    @Test
    void anAnswerWhereNothingWorkedIsAFailure() {
        MessageEmbed embed = render("{\"data\":{\"targeted\":[],\"failed\":["
            + "{\"uuid\":\"Scene.s.Token.a\",\"reason\":\"Not a targetable token\"},"
            + "{\"uuid\":\"Scene.s.Token.b\",\"reason\":\"Not a targetable token\"}]}}");

        assertEquals(EmbedFactory.COLOR_DANGER, embed.getColor());
        assertEquals("Nothing changed. Not a targetable token.", embed.getDescription());
    }

    @Test
    void anAnswerWhereSomeWorkedNamesTheFailures() {
        MessageEmbed embed = render("{\"encounterId\":\"c1\",\"removed\":[\"Scene.s.Token.a\"],"
            + "\"failed\":[{\"uuid\":\"Scene.s.Token.b\",\"reason\":\"No combatant found for this entity\"}]}");

        assertEquals(EmbedFactory.COLOR_SUCCESS, embed.getColor());
        assertTrue(embed.getDescription().startsWith("Done for 1. Failed for 1: No combatant found"),
            embed.getDescription());
    }

    @Test
    void anAnswerWithOnlyAFailedListIsAFailure() throws Exception {
        MessageEmbed embed = StatusRenderer.render(
            new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"failed\":[{\"reason\":\"no token\"}]}"),
            "Target").embeds().get(0);

        assertEquals(io.github.threehats.portal.format.EmbedFactory.COLOR_DANGER.getRGB() & 0xFFFFFF,
            embed.getColorRaw() & 0xFFFFFF);
        assertEquals("Failed for 1: no token.", embed.getDescription());
    }

    @Test
    void anAnswerWithAnErrorTextIsAFailure() throws Exception {
        MessageEmbed embed = StatusRenderer.render(
            new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"error\":\"The scene has no token.\"}"),
            "Target").embeds().get(0);

        assertEquals(io.github.threehats.portal.format.EmbedFactory.COLOR_DANGER.getRGB() & 0xFFFFFF,
            embed.getColorRaw() & 0xFFFFFF);
        assertEquals("The scene has no token.", embed.getDescription());
    }

    private static void assertPartSuccess(String answer) {
        MessageEmbed embed = render(answer);

        assertEquals(EmbedFactory.COLOR_SUCCESS, embed.getColor());
        assertEquals("Done for 3. Failed for 1: Entity not found.", embed.getDescription());
    }

    private static final String ONE_FAILED = "\"failed\":[{\"uuid\":\"x\",\"reason\":\"Entity not found\"}]";

    @Test
    void anEncounterAnswerWithAddedTokensAndOneFailureIsAPartSuccess() {
        assertPartSuccess("{\"added\":[\"a\",\"b\",\"c\"]," + ONE_FAILED + "}");
    }

    @Test
    void anAnswerWithUpdatedValuesAndOneFailureIsAPartSuccess() {
        assertPartSuccess("{\"data\":{\"updated\":[\"a\",\"b\",\"c\"]," + ONE_FAILED + "}}");
    }

    @Test
    void anImageOrPromptAnswerWithUsersAndOneFailureIsAPartSuccess() {
        assertPartSuccess("{\"users\":[\"u1\",\"u2\",\"u3\"]," + ONE_FAILED + "}");
    }

    @Test
    void aRollRequestAnswerWithCharactersAndOneFailureIsAPartSuccess() {
        assertPartSuccess("{\"characters\":[{\"id\":\"a\"},{\"id\":\"b\"},{\"id\":\"c\"}]," + ONE_FAILED + "}");
    }

    @Test
    void anErrorValueThatIsNotATextIsNotAFailure() {
        for (String value : new String[] {"null", "false", "0"}) {
            MessageEmbed embed = render("{\"success\":true,\"error\":" + value + "}");

            assertEquals(EmbedFactory.COLOR_SUCCESS, embed.getColor(), value);
            assertEquals("Done.", embed.getDescription(), value);
        }
    }
}
