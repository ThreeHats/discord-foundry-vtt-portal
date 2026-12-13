package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.awt.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Formats the roll result JSON from the relay into Discord embeds.
 */
public final class RollFormatter {

    private RollFormatter() {}

    /** True only for a roll event that all players can see: {@code rollMode} is {@code "public"}. */
    public static boolean isPublic(JsonNode rollNode) {
        return "public".equals(rollNode.path("rollMode").asText(null));
    }

    /**
     * True when the answer holds a roll: a formula or a total. A death save above 0 HP and a
     * spell with no attack or damage give an answer with no roll.
     */
    public static boolean hasRoll(JsonNode rollNode) {
        if (rollNode == null) return false;
        JsonNode r = rollNode.has("roll") ? rollNode.get("roll") : rollNode;
        if (r == null || r.isNull() || r.isMissingNode()) return false;
        return r.hasNonNull("formula") || r.hasNonNull("total") || r.hasNonNull("rollTotal");
    }

    /**
     * Formats a roll node from /roll, /dnd5e/skill-check, /dnd5e/ability-save and similar.
     * Handles both the "roll" sub-object and a flat roll node (from the /rolls list).
     */
    public static MessageEmbed formatRoll(JsonNode rollNode, String title, String rollerName) {
        if (rollNode == null) rollNode = MissingNode.getInstance();
        JsonNode r = rollNode.has("roll") ? rollNode.get("roll") : rollNode;

        String total = number(r.hasNonNull("total") ? r.get("total") : r.path("rollTotal"));
        boolean[] outcome = critAndFumble(r);
        boolean isCrit = outcome[0];
        boolean isFumble = outcome[1];
        String formula  = EmbedFactory.cut(EmbedFactory.text(r, "formula", "?"), MAX_FORMULA);
        String flavor   = plain(EmbedFactory.text(rollNode, "flavor", null));
        String heading  = plain(title);

        Color color = isCrit ? EmbedFactory.COLOR_CRIT
                   : isFumble ? EmbedFactory.COLOR_FUMBLE
                   : EmbedFactory.COLOR_NORMAL;

        String displayTitle = heading != null ? heading : (flavor != null ? flavor : "Roll");
        if (isCrit)   displayTitle += " — **CRITICAL HIT!**";
        if (isFumble) displayTitle += " — **FUMBLE!**";

        EmbedBuilder eb = new EmbedBuilder()
            .setColor(color)
            .setTitle(displayTitle);

        if (rollerName != null && !rollerName.isBlank()) {
            eb.setAuthor(EmbedFactory.cut(rollerName.strip(), MessageEmbed.AUTHOR_MAX_LENGTH));
        }

        // An embed title does not render a custom emoji reliably, thus the icon goes
        // into the description, which does.
        StringBuilder desc = new StringBuilder();
        if (isCrit)   desc.append(Emojis.prefix("ui", "crit"));
        if (isFumble) desc.append(Emojis.prefix("ui", "fumble"));
        if (flavor != null && !flavor.isBlank() && !flavor.equals(displayTitle)) {
            desc.append("*").append(flavor).append("*\n");
        }
        if (!formula.equals(displayTitle)) {
            desc.append("**").append(formula).append("**\n");
        }
        desc.append("= **").append(total).append("**");
        eb.setDescription(desc.toString());

        String diceBreakdown = buildDiceBreakdown(r);
        if (!diceBreakdown.isBlank()) {
            EmbedFactory.addField(eb, "Dice", diceBreakdown, false);
        }

        // A death save answer carries the tally of the character. The reader needs the
        // count, not the one roll: three marks end the fight for that character. The tally
        // is on the outer node, next to the roll.
        String tally = CharacterSheetBuilder.deathSaveTally(deathSaves(rollNode, r));
        if (!tally.isBlank()) {
            EmbedFactory.addField(eb, "Death Saves", Emojis.prefix("ui", "death_save") + tally, false);
        }

        return eb.build();
    }

    /**
     * A number as text. A whole number shows no decimal point, and a number with a
     * fraction keeps it: a total of 3.5 is not a total of 3. A text that holds a number
     * counts as that number. Each other node gives 0.
     */
    static String number(JsonNode node) {
        double value = node == null ? Double.NaN : node.asDouble(Double.NaN);
        if (!Double.isFinite(value)) return "0";
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** The longest heading and the longest flavor of a roll card. */
    private static final int MAX_HEADING = 200;

    /** The longest formula of a roll card. */
    private static final int MAX_FORMULA = 1000;

    /**
     * A heading or a flavor as one plain line, or null when it holds no text.
     *
     * <p>The flavor of a Foundry roll is HTML, and a module can make it long. The heading of
     * a roll from the event stream is that flavor.
     */
    private static String plain(String text) {
        if (text == null) return null;
        String line = FoundryHtml.toPlainLine(text, MAX_HEADING);
        return line.isBlank() ? null : line;
    }

    /**
     * Tells if a roll is a critical or a fumble, as {@code [critical, fumble]}.
     *
     * A critical and a fumble belong to a d20 only, thus a roll without a d20 is neither.
     * This matters because the relay computes the flag of the generic /roll endpoint
     * against the face count of the first term. Thus "2d6 + 4d12" reports a critical when
     * a d12 shows a 6, and reports a fumble when the d6 shows a 1.
     *
     * A roll with a d20 keeps the flag of the relay, because the dnd5e system knows the
     * critical range of the character, which can start below 20. If both flags are set,
     * the kept d20 results decide. If they still disagree, the roll gets no label.
     */
    private static boolean[] critAndFumble(JsonNode r) {
        boolean flagCrit = r.path("isCritical").asBoolean(false);
        boolean flagFumble = r.path("isFumble").asBoolean(false);
        if (!flagCrit && !flagFumble) return new boolean[] {false, false};
        if (!hasDie(r, 20)) return new boolean[] {false, false};
        if (!(flagCrit && flagFumble)) return new boolean[] {flagCrit, flagFumble};

        boolean rolledMax = hasActiveResult(r, 20, 20);
        boolean rolledOne = hasActiveResult(r, 20, 1);
        if (rolledMax == rolledOne) return new boolean[] {false, false};
        return new boolean[] {rolledMax, rolledOne};
    }

    /** The death save tally of the answer, from the outer node or from the roll node. */
    private static JsonNode deathSaves(JsonNode rollNode, JsonNode r) {
        JsonNode outer = rollNode.path("deathSaves");
        return outer.isMissingNode() ? r.path("deathSaves") : outer;
    }

    /** Tells if the roll used a die with this face count. */
    private static boolean hasDie(JsonNode r, int faces) {
        for (JsonNode die : r.path("dice")) {
            if (EmbedFactory.asInt(die, "faces", 0) == faces) return true;
        }
        return false;
    }

    /** Tells if a die that the roll kept shows this value. */
    private static boolean hasActiveResult(JsonNode r, int faces, int value) {
        for (JsonNode die : r.path("dice")) {
            if (EmbedFactory.asInt(die, "faces", 0) != faces) continue;
            for (JsonNode result : die.path("results")) {
                boolean active = !result.has("active") || result.get("active").asBoolean();
                if (active && EmbedFactory.asInt(result, "result", 0) == value) return true;
            }
        }
        return false;
    }

    /**
     * The dice of a roll. A die that has a face icon shows the face that came up, thus a
     * natural 20 and a natural 1 are visible at a glance. A die that has no icon, and a
     * die that the roll dropped, shows its number. A dropped number keeps the strike-out,
     * which an icon cannot show.
     */
    private static String buildDiceBreakdown(JsonNode r) {
        if (!r.has("dice") || !r.get("dice").isArray()) return "";
        List<String> parts = new ArrayList<>();
        for (JsonNode die : r.get("dice")) {
            int faces = EmbedFactory.asInt(die, "faces", 0);
            StringBuilder icons = new StringBuilder();
            List<String> numbers = new ArrayList<>();
            if (die.has("results") && die.get("results").isArray()) {
                for (JsonNode result : die.get("results")) {
                    int val = EmbedFactory.asInt(result, "result", 0);
                    boolean active = !result.has("active") || result.get("active").asBoolean();
                    String face = active ? Emojis.face(faces, val) : "";
                    if (!face.isEmpty()) {
                        icons.append(face);
                    } else {
                        numbers.add(active ? String.valueOf(val) : "~~" + val + "~~");
                    }
                }
            }
            StringBuilder line = new StringBuilder();
            if (icons.isEmpty()) line.append(Emojis.prefix("die", "d" + faces));
            line.append(icons);
            if (!numbers.isEmpty()) {
                if (!icons.isEmpty()) line.append(" ");
                line.append("[").append(String.join(", ", numbers)).append("]");
            }
            line.append(" (d").append(faces).append(")");
            parts.add(line.toString());
        }
        return String.join("\n", parts);
    }
}
