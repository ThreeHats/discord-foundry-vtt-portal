package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.RenderKind;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that every renderer answers, and that none of them breaks an embed limit. */
class RenderersTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void formatsARollThroughTheRollFormatter() {
        RenderResult result = Renderers.render(RenderKind.ROLL, RenderInput
            .of(json("{\"data\":{\"formula\":\"1d20+5\",\"total\":18}}"))
            .withTitle("Athletics").withSubject("Vex"));

        MessageEmbed embed = result.embeds().get(0);
        assertEquals("Athletics", embed.getTitle());
        assertEquals("Vex", embed.getAuthor().getName());
        assertTrue(embed.getDescription().contains("18"));
    }

    @Test
    void drawsTheCharacterSheetForAnActorAnswer() {
        JsonNode actor = json("{\"stats\":{\"name\":\"Vex\",\"hp\":{\"value\":12,\"max\":20},"
            + "\"ac\":16,\"level\":3},\"abilities\":{\"str\":{\"value\":14,\"mod\":2}},"
            + "\"details\":{\"class\":\"Ranger\"},\"spells\":{},\"conditions\":[]}");

        MessageEmbed embed = Renderers.render(RenderKind.ENTITY, RenderInput.of(actor))
            .embeds().get(0);

        assertTrue(embed.getTitle().startsWith("Vex — Level 3"));
        assertTrue(embed.isSendable());
    }

    @Test
    void drawsAGenericCardForAnyOtherDocument() {
        MessageEmbed embed = Renderers.render(RenderKind.ENTITY, RenderInput
            .of(json("{\"data\":{\"name\":\"Torch\",\"type\":\"equipment\",\"uuid\":\"Item.abc\","
                + "\"weight\":1,\"price\":\"1 cp\"}}"))).embeds().get(0);

        assertEquals("Torch", embed.getTitle());
        assertTrue(embed.getDescription().contains("equipment"));
        assertTrue(embed.getFields().stream().anyMatch(f -> f.getName().equals("weight")));
        assertTrue(embed.isSendable());
    }

    @Test
    void aGenericCardShowsATextFieldWithNoMarkupAndNoSecretBlock() {
        MessageEmbed embed = Renderers.render(RenderKind.ENTITY, RenderInput.of(json("""
            {"data": {"name": "Rumors", "uuid": "RollTable.abc", "formula": "1d4", "replacement": true,
            "description": "<p>What the town <strong>says</strong> &amp; hears.</p><section class='secret' id='secret-1'><p>The mayor lies</p></section>",
            "img": "<p>only markup</p>", "empty": "<p></p>"}}"""))).embeds().get(0);

        MessageEmbed.Field description = embed.getFields().stream()
            .filter(f -> f.getName().equals("description")).findFirst().orElseThrow();
        assertEquals("What the town **says** & hears.", description.getValue());
        assertTrue(embed.getFields().stream().anyMatch(f -> f.getName().equals("formula") && f.getValue().equals("1d4")));
        assertTrue(embed.getFields().stream().anyMatch(f -> f.getName().equals("replacement") && f.getValue().equals("true")));
        assertFalse(embed.getFields().stream().anyMatch(f -> f.getName().equals("empty")), "markup with no text gives no field");
    }

    @Test
    void writesAShortConfirmationLine() {
        MessageEmbed ok = Renderers.render(RenderKind.STATUS, RenderInput
            .of(json("{\"success\":true,\"message\":\"Scene changed.\"}")).withTitle("Scene"))
            .embeds().get(0);
        MessageEmbed bad = Renderers.render(RenderKind.STATUS, RenderInput
            .of(json("{\"success\":false,\"error\":\"No such scene.\"}")).withTitle("Scene"))
            .embeds().get(0);

        assertEquals("Scene", ok.getTitle());
        assertEquals("Scene changed.", ok.getDescription());
        assertEquals("Scene", bad.getTitle());
        assertEquals("No such scene.", bad.getDescription());
    }

    @Test
    void attachesAnImageAndPointsTheEmbedAtIt() {
        RenderResult result = Renderers.render(RenderKind.IMAGE,
            RenderInput.binary(new byte[] {1, 2, 3}, "scene map.webp").withTitle("Map"));

        assertEquals(1, result.files().size());
        assertEquals("scene_map.webp", result.files().get(0).getName());
        assertEquals("attachment://scene_map.webp", result.embeds().get(0).getImage().getUrl());
    }

    @Test
    void reportsMissingImageDataInsteadOfFailing() {
        MessageEmbed embed = Renderers.render(RenderKind.IMAGE,
            RenderInput.binary(new byte[0], "x.png").withTitle("Map")).embeds().get(0);

        assertEquals("Map", embed.getTitle());
    }

    @Test
    void addsAnExtensionToAnAttachmentNameThatHoldsNone() {
        assertEquals("sheet.png", ImageRenderer.safeName("sheet"));
        assertEquals("image.png", ImageRenderer.safeName("  "));
        assertEquals("a_b.jpg", ImageRenderer.safeName("a b.jpg"));
    }

    @Test
    void fallsBackToAJsonSummaryWithNoRenderer() {
        MessageEmbed embed = Renderers.render(null, RenderInput
            .of(json("{\"anything\":1}")).withTitle("Answer")).embeds().get(0);

        assertTrue(embed.getDescription().startsWith("```json"));
        assertTrue(embed.isSendable());
    }

    @Test
    void cutsALongJsonSummaryAndSaysSo() {
        StringBuilder big = new StringBuilder("{\"a\":\"");
        big.append("x".repeat(9000)).append("\"}");

        MessageEmbed embed = Renderers.render(RenderKind.RAW, RenderInput.of(json(big.toString())))
            .embeds().get(0);

        assertTrue(embed.getDescription().length() <= EmbedLimits.MAX_DESCRIPTION);
        assertNotNull(embed.getFooter());
        assertTrue(embed.getFooter().getText().contains("first"));
        assertTrue(embed.isSendable());
    }

    @Test
    void refusesAFieldThatWouldBreakTheTotalLimit() {
        EmbedBuilder eb = new EmbedBuilder().setTitle("t");
        int added = 0;
        while (EmbedLimits.addField(eb, "name", "v".repeat(1000), false)) {
            added++;
        }

        assertTrue(added <= EmbedLimits.MAX_FIELDS);
        assertTrue(eb.length() <= EmbedLimits.MAX_TOTAL);
        assertTrue(eb.isValidLength());
    }

    @Test
    void cutsAFieldValueToTheDiscordLimit() {
        EmbedBuilder eb = new EmbedBuilder().setTitle("t");
        assertTrue(EmbedLimits.addField(eb, "n", "v".repeat(5000), false));

        assertEquals(EmbedLimits.MAX_FIELD_VALUE, eb.getFields().get(0).getValue().length());
    }

    @Test
    void sealsAnOversizedEmbedIntoASendableOne() {
        EmbedBuilder eb = new EmbedBuilder().setTitle("t");
        for (int i = 0; i < 10; i++) {
            eb.addField("n" + i, "v".repeat(1000), false);
        }

        MessageEmbed embed = EmbedLimits.seal(eb);

        assertTrue(embed.isSendable());
        assertFalse(embed.getFields().isEmpty());
    }

    @Test
    void aJournalPageShowsItsSecretBlocksOnlyToAGm() {
        JsonNode page = json("""
            {"uuid": "JournalEntry.x", "page": {"name": "Blackwood Manor", "content":
            "<p>Open</p><section class='secret' id='secret-1'><p>The butler is the murderer</p></section>"}}""");

        String forPlayer = Renderers.render(RenderKind.ENTITY, RenderInput.of(page))
            .embeds().get(0).getDescription();
        String forGm = Renderers.render(RenderKind.ENTITY, RenderInput.of(page).withGm(true))
            .embeds().get(0).getDescription();

        assertEquals("Open", forPlayer);
        assertEquals("Open\n\nThe butler is the murderer", forGm);
    }

    @Test
    void aJournalPageThatStartsWithAStoredImageShowsItsText() {
        String image = "<img src='data:image/png;base64," + "A".repeat(80_000) + "'>";
        JsonNode page = MAPPER.createObjectNode().set("page", MAPPER.createObjectNode()
            .put("name", "Old page").put("content", image + "<p>The page text.</p>"));

        assertEquals("The page text.",
            Renderers.render(RenderKind.ENTITY, RenderInput.of(page)).embeds().get(0).getDescription());
    }

    @Test
    void theGmFlagStaysThroughEachCopy() {
        RenderInput input = RenderInput.of(json("{}")).withGm(true)
            .withTitle("t").withSubject("s").withPage(1).withToken("k").withUploadLimit(5);

        assertTrue(input.gm());
        assertFalse(RenderInput.of(json("{}")).gm());
        assertFalse(RenderInput.binary(new byte[0], "x.png").gm());
    }

    @Test
    void keepsARollCardWithALongAbilityAndManyDamageRollsSendable() {
        StringBuilder damage = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            damage.append(i == 0 ? "" : ",").append("{\"formula\":\"").append("2d6+".repeat(400))
                .append("1\",\"total\":7,\"type\":\"fire\"}");
        }
        String ability = "A".repeat(7000);

        MessageEmbed used = Renderers.render(RenderKind.ROLL, RenderInput
            .of(json("{\"ability\":\"" + ability + "\"}"))).embeds().get(0);
        MessageEmbed attack = Renderers.render(RenderKind.ROLL, RenderInput
            .of(json("{\"ability\":\"" + ability + "\",\"formula\":\"1d20\",\"total\":12,"
                + "\"damageRolls\":[" + damage + "]}"))).embeds().get(0);
        MessageEmbed onlyDamage = Renderers.render(RenderKind.ROLL, RenderInput
            .of(json("{\"damageRolls\":[" + damage + "]}"))).embeds().get(0);

        assertTrue(used.isSendable());
        assertTrue(attack.isSendable());
        assertFalse(attack.getFields().isEmpty());
        assertTrue(onlyDamage.isSendable());
    }

    @Test
    void showsAJournalPageWhoseImageUrlDiscordRefuses() {
        MessageEmbed embed = Renderers.render(RenderKind.ENTITY, RenderInput
            .of(json("{\"page\":{\"name\":\"Map\",\"src\":\"https://ex ample.com/a b.png\"}}")))
            .embeds().get(0);

        assertEquals("Map", embed.getTitle());
        assertEquals("`https://ex ample.com/a b.png`", embed.getDescription());
    }

    @Test
    void cutsALongTitleOfAnErrorCardAndNamesABlankOne() {
        assertEquals(256, io.github.threehats.portal.format.EmbedFactory.error("t".repeat(300), "d").getTitle().length());
        assertEquals("Error", io.github.threehats.portal.format.EmbedFactory.error(" ", "d").getTitle());
        assertEquals("Done", io.github.threehats.portal.format.EmbedFactory.success(null, "d".repeat(5000)).getTitle());
    }

    @Test
    void givesAStatusCardForARollAnswerWithNoRoll() {
        MessageEmbed embed = Renderers.render(RenderKind.ROLL, RenderInput
            .of(json("{\"data\":{\"message\":\"The character is not at 0 HP.\"}}"))
            .withTitle("Death save")).embeds().get(0);
        MessageEmbed empty = Renderers.render(RenderKind.ROLL, RenderInput.of(json("{}")))
            .embeds().get(0);

        assertEquals("Death save", embed.getTitle());
        assertEquals("The character is not at 0 HP.", embed.getDescription());
        assertEquals("Done.", empty.getDescription());
    }

    @Test
    void rendersAnAnswerWithABlankNameOrNoTitle() {
        MessageEmbed page = Renderers.render(RenderKind.ENTITY, RenderInput
            .of(json("{\"page\":{\"name\":\"\",\"content\":\"<p>Text</p>\"}}"))).embeds().get(0);
        MessageEmbed document = Renderers.render(RenderKind.ENTITY, RenderInput
            .of(json("{\"data\":{\"name\":\" \",\"type\":\"equipment\"}}"))).embeds().get(0);
        MessageEmbed draw = Renderers.render(RenderKind.ROLL, RenderInput
            .of(json("{\"tableId\":\"t1\",\"results\":[{\"text\":\"Flask\"}]}"))).embeds().get(0);

        assertEquals("Journal page", page.getTitle());
        assertEquals("Document", document.getTitle());
        assertEquals("**Flask**", draw.getDescription());
        assertEquals(null, EmbedLimits.title(new EmbedBuilder().setDescription("x"), " ").build().getTitle());
    }

    @Test
    void cutsALongCalendarNameInTheFooterOfTheTime() {
        MessageEmbed embed = Renderers.render(RenderKind.TIME, RenderInput
            .of(json("{\"worldTime\":60,\"source\":\"" + "c".repeat(3000) + "\"}"))).embeds().get(0);

        assertEquals(MessageEmbed.TEXT_MAX_LENGTH, embed.getFooter().getText().length());
    }

    @Test
    void givesAStatusCardForADistanceThatIsNotFinite() {
        MessageEmbed embed = Renderers.render(RenderKind.DISTANCE, RenderInput
            .of(json("{\"distance\":1e400,\"units\":\"ft\"}"))).embeds().get(0);

        assertEquals("Done.", embed.getDescription());
    }

    @Test
    void keepsTheCountOfTheUserLinesWhenAPromptHasLongOptionsAndLongAnswers() {
        StringBuilder options = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            options.append(i == 0 ? "" : ",").append("\"Option number ").append(i).append("\"");
        }
        StringBuilder responses = new StringBuilder();
        for (int i = 0; i < 25; i++) {
            responses.append(i == 0 ? "" : ",").append("{\"targetName\":\"").append("N".repeat(200))
                .append("\",\"responded\":true,\"value\":\"").append("v".repeat(300)).append("\"}");
        }

        MessageEmbed embed = Renderers.render(RenderKind.PROMPT, RenderInput
            .of(json("{\"status\":\"pending\",\"detail\":{\"question\":\"Which door?\",\"options\":[" + options
                + "]},\"responses\":[" + responses + "]}"))).embeds().get(0);

        assertTrue(embed.isSendable());
        assertTrue(embed.getDescription().contains("- **NNN"), "the card shows the first user line");
        assertTrue(embed.getDescription().matches("(?s).*\\n- and \\d+ more$"), "the card counts the rest");
    }

    @Test
    void attachesAFileUpToTheUploadLimitOfTheGuild() {
        byte[] nineMegabytes = new byte[9 * 1024 * 1024];

        RenderResult accepted = Renderers.render(RenderKind.IMAGE, RenderInput
            .binary(nineMegabytes, "map.webp").withUploadLimit(50L * 1024 * 1024));
        RenderResult refused = Renderers.render(RenderKind.IMAGE, RenderInput
            .binary(nineMegabytes, "map.webp").withUploadLimit(1024 * 1024));

        assertEquals(1, accepted.files().size());
        assertEquals("attachment://map.webp", accepted.embeds().get(0).getImage().getUrl());
        assertTrue(refused.files().isEmpty());
        assertEquals("The file is 9216 kB. This server accepts 1024 kB.",
            refused.embeds().get(0).getDescription());
    }

    @Test
    void setsNoEmbedImageForAFileThatIsNotAPicture() {
        RenderResult result = Renderers.render(RenderKind.IMAGE, RenderInput
            .binary(new byte[] {1, 2, 3}, "rules.pdf"));

        assertEquals(1, result.files().size());
        assertEquals(null, result.embeds().get(0).getImage());
        assertEquals("The file is `rules.pdf`.", result.embeds().get(0).getDescription());
    }

    @Test
    void givesACardForAnAnswerThatIsAJavaNull() {
        MessageEmbed document = Renderers.render(RenderKind.ENTITY, RenderInput.binary(new byte[0], "x"))
            .embeds().get(0);
        MessageEmbed roll = io.github.threehats.portal.format.RollFormatter.formatRoll(null, "Roll", null);

        assertEquals("Document", document.getTitle());
        assertEquals("Roll", roll.getTitle());
    }
}
