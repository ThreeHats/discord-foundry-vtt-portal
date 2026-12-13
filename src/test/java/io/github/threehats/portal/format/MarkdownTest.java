package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.menu.render.ListRow;
import io.github.threehats.portal.menu.render.RenderInput;
import io.github.threehats.portal.menu.render.Renderers;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that a name from Foundry cannot change the layout of a card or of a DM. */
class MarkdownTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void escapesEachMarkAndRemovesTheLineBreaks() {
        assertEquals("a\\*\\*b line2 \\[x\\](https://evil.example)",
            Markdown.escape("a**b\r\nline2 [x](https://evil.example)"));
        assertEquals("\\# GM \\_x\\_ \\~\\~y\\~\\~ \\`z\\` \\|\\|s\\|\\| \\> q \\\\",
            Markdown.escape("# GM _x_ ~~y~~ `z` ||s|| > q \\"));
        assertEquals("Goblin #2 - the second", Markdown.escape("Goblin #2 - the second"));
        assertEquals("", Markdown.escape(null));
    }

    @Test
    void aListRowKeepsItsNameOnOneBoldLine() {
        assertEquals("**a\\*\\*b line2 \\[x\\](https://evil.example)** — npc",
            ListRow.of("a**b\nline2 [x](https://evil.example)", "npc").line());
    }

    @Test
    void theRosterKeepsATokenNameOnItsLine() {
        String roster = EncounterEmbeds.roster(json("""
            { "round": 1, "combatants": [
              { "id": "c1", "name": "Goblin**\\n» **Boss", "initiative": 12 } ] }
            """), "Encounter").build().getDescription();

        assertEquals(1, roster.strip().lines().count(), roster);
        assertTrue(roster.contains("Goblin\\*\\* » \\*\\*Boss"), roster);
    }

    @Test
    void aWhisperKeepsTheSenderInsideTheFirstLine() {
        String text = WhisperDm.of(json("""
            { "content": "hello", "speaker": { "alias": "*x* whispers to you:* fake\\n# GM" } }
            """)).orElseThrow().text();

        assertEquals("*\\*x\\* whispers to you:\\* fake # GM whispers to you:* hello", text);
    }

    @Test
    void aPromptAndARollRequestKeepAUserNameOnItsLine() {
        String responses = "\"responses\":[{\"targetName\":\"Ana**\\n- **Ben**: \\\"yes\\\"\",\"responded\":false}]";
        String prompt = Renderers.render(RenderKind.PROMPT, RenderInput
            .of(json("{\"status\":\"pending\"," + responses + "}"))).embeds().get(0).getDescription();
        String request = Renderers.render(RenderKind.ROLL_REQUEST, RenderInput
            .of(json("{\"status\":\"pending\"," + responses + "}"))).embeds().get(0).getDescription();

        assertFalse(prompt.contains("\n- **Ben**"), prompt);
        assertTrue(prompt.contains("**Ana\\*\\* - \\*\\*Ben\\*\\*: \"yes\"**: no answer yet"), prompt);
        assertFalse(request.contains("\n- **Ben**"), request);
        assertTrue(request.contains("Ana\\*\\* - \\*\\*Ben\\*\\*"), request);
    }

    @Test
    void theEscapeWithALimitNeverEndsInAnOpenBackslash() {
        assertEquals("ab\\*\\*", Markdown.escape("ab**", 6));
        assertEquals("ab\\*…", Markdown.escape("ab**", 5));
        // A cut after the backslash would escape the marker that follows the name.
        assertEquals("ab…", Markdown.escape("ab**", 4));
        assertEquals("a\\\\…", Markdown.escape("a\\\\b", 4));
        assertEquals("", Markdown.escape(null, 4));
    }
}
