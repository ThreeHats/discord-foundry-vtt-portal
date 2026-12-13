package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WhisperDmTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode msg(String json) throws Exception {
        return JSON.readTree(json.replace('\'', '"'));
    }

    private static JsonNode notice(String kind) throws Exception {
        return msg("{'content':'<b>" + kind + "</b>','speaker':{'alias':'REST API Module'},"
            + "'flags':{'foundry-rest-api':{'notice':'" + kind + "'}}}");
    }

    @Test
    void routineModuleNoticesGetNoDm() throws Exception {
        for (String kind : new String[] {"macro-execute", "relay-connect", "relay-disconnect"}) {
            assertTrue(WhisperDm.of(notice(kind)).isEmpty(), kind);
        }
    }

    @Test
    void securityModuleNoticesGetADm() throws Exception {
        for (String kind : new String[] {"settings-change", "execute-js"}) {
            Optional<WhisperDm.Dm> dm = WhisperDm.of(notice(kind));
            assertTrue(dm.isPresent(), kind);
            assertEquals("*REST API Module whispers to you:* **" + kind + "**", dm.get().text());
        }
    }

    @Test
    void theLinkCardAndItsCodeGetNoDm() throws Exception {
        assertTrue(WhisperDm.of(msg("{'content':'Discord user a (@a) wants to link to this Foundry user.',"
            + "'flags':{'foundry-rest-api':{'playerPrompt':{'question':'q'}}}}")).isEmpty());
        assertTrue(WhisperDm.of(msg("{'content':'Nick: X5QQUY',"
            + "'flags':{'foundry-rest-api':{'playerPromptResponse':{'answer':'X5QQUY'}}}}")).isEmpty());
    }

    @Test
    void aDnd5eRequestCardGetsNoDm() throws Exception {
        assertTrue(WhisperDm.of(msg("{'content':'<div class=\\'dnd5e2 chat-card request-card\\'><button>"
            + "DC 10 Concentration</button></div>','speaker':{'alias':'goremor'},'flags':{}}")).isEmpty());
    }

    @Test
    void aWhisperedRollShowsTheFormulaAndTheTotal() throws Exception {
        Optional<WhisperDm.Dm> dm = WhisperDm.of(msg("{'content':'9','flavor':'Secret check',"
            + "'author':{'id':'gm','name':'Gamemaster'},'speaker':{},'flags':{},"
            + "'rolls':[{'formula':'1d20 + 3','total':9,'dice':[{'faces':20,'results':[{'result':6,'active':true}]}]}]}"));
        assertTrue(dm.isPresent());
        assertEquals("*Gamemaster whispers a roll to you*", dm.get().text());
        assertNotNull(dm.get().embed());
        assertEquals("Secret check", dm.get().embed().getTitle());
        assertTrue(dm.get().embed().getDescription().contains("1d20 + 3"), dm.get().embed().getDescription());
        assertTrue(dm.get().embed().getDescription().contains("**9**"), dm.get().embed().getDescription());
    }

    @Test
    void aPlainWhisperKeepsItsText() throws Exception {
        Optional<WhisperDm.Dm> dm = WhisperDm.of(msg("{'content':'<p>Meet me at the inn</p>',"
            + "'author':{'name':'Gamemaster'},'speaker':{'alias':'Innkeeper'},'flags':{}}"));
        assertTrue(dm.isPresent());
        assertEquals("*Innkeeper whispers to you:* Meet me at the inn", dm.get().text());
        assertNull(dm.get().embed());
    }

    @Test
    void aPromptFromASenderWithALongNameFitsInOneMessage() throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode msg = new com.fasterxml.jackson.databind.ObjectMapper()
            .createObjectNode();
        msg.put("content", "<p>card</p>");
        msg.putObject("speaker").put("alias", "A".repeat(600));
        msg.putObject("flags").putObject(WhisperDm.MODULE_ID).putObject("playerPrompt")
            .put("question", "word ".repeat(320));

        String text = WhisperDm.of(msg).orElseThrow().text();

        assertTrue(text.length() <= net.dv8tion.jda.api.entities.Message.MAX_CONTENT_LENGTH, "length " + text.length());
        assertTrue(text.startsWith("*" + "A".repeat(79) + "… asks you:* word"), text.substring(0, 120));
    }

    @Test
    void aWhisperThatOnlyNamesTheRequestCardStillGoesOut() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();

        assertTrue(WhisperDm.of(mapper.readTree(
            "{\"content\":\"<p>Look at the request-card that I sent</p>\",\"author\":{\"name\":\"Ana\"}}")).isPresent());
        assertTrue(WhisperDm.of(mapper.readTree(
            "{\"content\":\"<div class='dnd5e2 chat-card request-card'><button>Roll</button></div>\"}")).isEmpty());
    }

    @Test
    void aWhisperWhoseRollIsNotAnObjectGoesOutAsText() throws Exception {
        String text = WhisperDm.of(new com.fasterxml.jackson.databind.ObjectMapper().readTree(
            "{\"content\":\"17\",\"rolls\":[\"{}\"],\"author\":{\"name\":\"Ana\"}}")).orElseThrow().text();

        assertEquals("*Ana whispers to you:* 17", text);
    }
}
