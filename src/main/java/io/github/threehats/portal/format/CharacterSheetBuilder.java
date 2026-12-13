package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditBuilder;
import net.dv8tion.jda.api.utils.messages.MessageEditData;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Builds a persistent character sheet message for Discord. The actor data comes
 * from the D&D 5e relay endpoint /dnd5e/get-actor-details.
 */
public final class CharacterSheetBuilder {

    private CharacterSheetBuilder() {}

    private static final Map<String, String> ABILITY_LABELS = Map.of(
        "str", "STR", "dex", "DEX", "con", "CON",
        "int", "INT", "wis", "WIS", "cha", "CHA"
    );

    private static final String[] ABILITIES = {"str", "dex", "con", "int", "wis", "cha"};

    /**
     * Builds a new message (embed + action rows) for an actor sheet.
     * @param actorData  The full response from /dnd5e/get-actor-details (the "data" node)
     * @param actorUuid  The actor UUID that goes into the component IDs, so that a
     *                   button click routes back to this actor
     */
    public static MessageCreateData buildCreate(JsonNode actorData, String actorUuid) {
        return new MessageCreateBuilder()
            .setEmbeds(embed(actorData))
            .addComponents(actionRows(actorUuid))
            .build();
    }

    public static MessageEditData buildEdit(JsonNode actorData, String actorUuid) {
        return new MessageEditBuilder()
            .setEmbeds(embed(actorData))
            .setComponents(actionRows(actorUuid))
            .build();
    }

    public static MessageEmbed embed(JsonNode data) {
        JsonNode stats      = data.path("stats");
        JsonNode abilities  = data.path("abilities");
        JsonNode details    = data.path("details");
        // The slots are in "spellSlots". "spells" next to it is the list of spell items.
        JsonNode spellSlots = data.path("spellSlots");
        JsonNode conditions = data.path("conditions");

        String name      = EmbedFactory.text(stats, "name", "Unknown");
        int hpCur        = EmbedFactory.asInt(stats.path("hp"), "value", 0);
        int hpMax        = EmbedFactory.asInt(stats.path("hp"), "max", 0);
        int hpTemp       = EmbedFactory.asInt(stats.path("hp"), "temp", 0);
        int ac           = EmbedFactory.asInt(stats, "ac", 0);
        int speed        = EmbedFactory.asInt(stats, "speed", 0);
        int level        = EmbedFactory.asInt(stats, "level", 0);
        int prof         = EmbedFactory.asInt(stats, "profBonus", 0);
        int initiative   = EmbedFactory.asInt(stats, "initBonus", 0);
        boolean inspired = stats.path("inspiration").asBoolean(false);
        String charClass = known(EmbedFactory.text(details, "class", ""));
        String race      = known(EmbedFactory.text(details, "race", ""));
        String origin    = known(EmbedFactory.text(details, "background", ""));
        String spellAbility = EmbedFactory.text(stats, "spellcastingAbility", "");
        int spellDc      = EmbedFactory.asInt(stats, "spellDc", 0);

        Color color = hpColor(hpCur, hpMax);
        String title = level > 0
            ? name + " — Level " + level + (charClass.isBlank() ? "" : " " + charClass)
            : name;

        EmbedBuilder eb = new EmbedBuilder().setTitle(EmbedFactory.title(title, "Unknown")).setColor(color);
        EmbedFactory.setPortrait(eb, stats);

        StringBuilder desc = new StringBuilder();
        desc.append(Emojis.prefix("ui", "hp")).append("HP ").append(EmbedFactory.hpBar(hpCur, hpMax));
        if (hpTemp > 0) desc.append(" ").append(Emojis.prefix("damage", "temphp")).append("(+").append(hpTemp).append(" temp)");
        desc.append("\n");
        desc.append(Emojis.prefix("ui", "ac")).append("AC **").append(ac).append("**");
        desc.append("   ").append(Emojis.prefix("ui", "initiative")).append("Init **").append(EmbedFactory.signed(initiative)).append("**");
        desc.append("   ").append(Emojis.prefix("ui", "speed")).append("Speed **").append(speed).append("** ft");
        if (prof > 0) desc.append("   ").append(Emojis.prefix("ui", "proficiency")).append("Prof **+").append(prof).append("**");
        // The relay sends no spell save DC yet, thus this line stays hidden.
        if (spellDc > 0 && !spellAbility.isBlank()) {
            desc.append("\n").append(Emojis.prefix("item", "spell")).append("Spell DC **").append(spellDc).append("** (")
                .append(spellAbility.toUpperCase(Locale.ROOT)).append(")");
        }

        // Race and background name the character as much as the class does, thus they go
        // next to the title.
        String originLine = join(icon("item", "race", race), icon("item", "background", origin));
        if (!originLine.isBlank()) desc.append("\n").append(originLine);

        String stateLine = join(
            inspired ? Emojis.prefix("ui", "inspiration") + "Inspiration" : "",
            deathSaveLine(stats, hpCur, hpMax));
        if (!stateLine.isBlank()) desc.append("\n").append(stateLine);

        String condStr = buildConditionString(conditions);
        if (!condStr.isBlank()) desc.append("\n").append(condStr);

        eb.setDescription(FoundryHtml.truncate(desc.toString(), MessageEmbed.DESCRIPTION_MAX_LENGTH));

        StringBuilder abilitySb = new StringBuilder();
        for (String key : ABILITIES) {
            JsonNode ab = abilities.path(key);
            int val = EmbedFactory.asInt(ab, "value", 0);
            int mod = EmbedFactory.asInt(ab, "mod", 0);
            boolean proficient = isProficient(ab);
            abilitySb.append(Emojis.prefix("ability", key)).append(ABILITY_LABELS.get(key))
                .append(" **").append(val).append("** (").append(EmbedFactory.signed(mod)).append(")")
                .append(proficient ? " " + Glyphs.PROFICIENT : "")
                .append("  ");
        }
        EmbedFactory.addField(eb, "Ability Scores", abilitySb.toString().trim(), false);

        StringBuilder savesSb = new StringBuilder();
        for (String key : ABILITIES) {
            JsonNode ab = abilities.path(key);
            boolean profSave = isProficient(ab);
            int saveBonus = EmbedFactory.asInt(ab, "save", EmbedFactory.asInt(ab, "mod", 0));
            if (profSave) {
                savesSb.append(Emojis.prefix("ability", key)).append(ABILITY_LABELS.get(key))
                    .append(" ").append(EmbedFactory.signed(saveBonus)).append("  ");
            }
        }
        if (!savesSb.isEmpty()) {
            EmbedFactory.addField(eb, "Proficient saves " + Glyphs.PROFICIENT, savesSb.toString().trim(), true);
        }

        String slotStr = buildSpellSlots(spellSlots);
        if (!slotStr.isBlank()) {
            EmbedFactory.addField(eb, "Spell Slots", slotStr, true);
        }

        return eb.build();
    }

    private static Color hpColor(int cur, int max) {
        if (max <= 0) return EmbedFactory.COLOR_NORMAL;
        double pct = (double) cur / max;
        if (pct > 0.5) return EmbedFactory.COLOR_SUCCESS;
        if (pct > 0.25) return EmbedFactory.COLOR_WARN;
        return EmbedFactory.COLOR_DANGER;
    }

    /**
     * The value, or "" when the relay has none for it.
     *
     * <p>The race, the background and the class come from an item of the character. The
     * relay sends "?" when the character carries no such item.
     */
    private static String known(String value) {
        return value == null || value.isBlank() || "?".equals(value) ? "" : value;
    }

    /** The label behind its icon, or "" when there is no label. */
    private static String icon(String category, String key, String label) {
        return label.isBlank() ? "" : Emojis.prefix(category, key) + label;
    }

    /** The parts that have text, three spaces apart. */
    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.isBlank()) continue;
            if (!sb.isEmpty()) sb.append("   ");
            sb.append(part);
        }
        return sb.toString();
    }

    /**
     * Tells if the character is proficient in the saving throw of this ability.
     *
     * <p>The relay sends the proficiency of dnd5e, which is a number: 0, 1 or 2. Jackson
     * reads any number other than 0 as true.
     */
    private static boolean isProficient(JsonNode ability) {
        return ability.path("proficient").asBoolean(false);
    }

    /**
     * The death save tally, as pips.
     *
     * <p>A healthy character has an empty tally. The line therefore stays hidden. It shows
     * when the character is down, or when a mark is already there.
     */
    private static String deathSaveLine(JsonNode stats, int hpCur, int hpMax) {
        JsonNode death = stats.path("deathSaves");
        if (death.isMissingNode()) return "";
        int success = EmbedFactory.asInt(death, "success", 0);
        int failure = EmbedFactory.asInt(death, "failure", 0);
        boolean down = hpMax > 0 && hpCur <= 0;
        if (success == 0 && failure == 0 && !down) return "";
        return Emojis.prefix("ui", "death_save") + "Death Saves  " + deathSaveTally(death);
    }

    /**
     * The successes and the failures of a death save, as two rows of pips.
     *
     * <p>{@link RollFormatter} draws the same text under a death save roll, thus the roll
     * card and the sheet always read the same. Gives "" when the relay sends no tally.
     */
    static String deathSaveTally(JsonNode death) {
        if (death == null || death.isMissingNode()) return "";
        return "Success " + pips(EmbedFactory.asInt(death, "success", 0), 3)
            + "  Failure " + pips(EmbedFactory.asInt(death, "failure", 0), 3);
    }

    /**
     * A row of pips: {@code filled} marked ones, then empty ones up to {@code total}.
     *
     * <p>The glyphs are those of the spell slots, which read as filled and empty. Thus a
     * marked death save and an open spell slot use the same filled pip.
     */
    static String pips(int filled, int total) {
        int marked = Math.max(0, Math.min(total, filled));
        return Glyphs.SLOT_OPEN.repeat(marked) + Glyphs.SLOT_USED.repeat(total - marked);
    }

    private static String buildConditionString(JsonNode conditions) {
        if (conditions == null || !conditions.isArray() || conditions.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("Conditions: ");
        boolean first = true;
        for (JsonNode c : conditions) {
            String label = EmbedFactory.text(c, "name", EmbedFactory.text(c, "id", "?"));
            if (!first) sb.append(", ");
            sb.append(Emojis.prefix("condition", EncounterEmbeds.conditionKey(c))).append(label);
            first = false;
        }
        return sb.toString();
    }

    /**
     * The spell slots, as pips.
     *
     * <p>The relay sends only the levels that the character can cast, thus a level with no
     * slot is absent and not zero.
     */
    private static String buildSpellSlots(JsonNode spellSlots) {
        if (spellSlots == null || spellSlots.isMissingNode()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 9; i++) {
            JsonNode slot = spellSlots.path("spell" + i);
            int max = EmbedFactory.asInt(slot, "max", 0);
            if (max <= 0) continue;
            sb.append(ordinal(i)).append(": ")
                .append(pips(EmbedFactory.asInt(slot, "value", 0), max)).append("  ");
        }
        // Warlock Pact Magic keeps its own slots, which recover on a short rest. The level
        // tells which spell level they cast at.
        JsonNode pact = spellSlots.path("pact");
        int pactMax = EmbedFactory.asInt(pact, "max", 0);
        if (pactMax > 0) {
            int level = EmbedFactory.asInt(pact, "level", 0);
            sb.append("Pact").append(level > 0 ? " (" + ordinal(level) + ")" : "").append(": ")
                .append(pips(EmbedFactory.asInt(pact, "value", 0), pactMax));
        }
        return sb.toString().trim();
    }

    private static String ordinal(int n) {
        return switch (n) {
            case 1 -> "1st"; case 2 -> "2nd"; case 3 -> "3rd";
            default -> n + "th";
        };
    }

    public static List<ActionRow> actionRows(String actorUuid) {
        List<ActionRow> rows = new ArrayList<>();

        List<SelectOption> checkOptions = new ArrayList<>();
        for (String key : ABILITIES) {
            checkOptions.add(SelectOption.of(ABILITY_LABELS.get(key) + " check", key));
        }
        rows.add(ActionRow.of(
            StringSelectMenu.create("sheet:check:" + actorUuid)
                .setPlaceholder("Roll ability check…")
                .addOptions(checkOptions)
                .build()
        ));

        List<SelectOption> saveOptions = new ArrayList<>();
        for (String key : ABILITIES) {
            saveOptions.add(SelectOption.of(ABILITY_LABELS.get(key) + " save", key));
        }
        rows.add(ActionRow.of(
            StringSelectMenu.create("sheet:save:" + actorUuid)
                .setPlaceholder("Roll saving throw…")
                .addOptions(saveOptions)
                .build()
        ));

        rows.add(ActionRow.of(
            Button.secondary("sheet:initiative:" + actorUuid, "Initiative"),
            Button.secondary("sheet:deathsave:" + actorUuid, "Death save"),
            Button.secondary("sheet:rest:short:" + actorUuid, "Short rest"),
            Button.secondary("sheet:rest:long:" + actorUuid, "Long rest")
        ));

        return rows;
    }
}
