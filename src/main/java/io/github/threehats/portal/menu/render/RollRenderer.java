package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.RollFormatter;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;

/**
 * A dice result.
 *
 * <p>The work is in {@link RollFormatter}, which already reads the roll shapes of the
 * relay, marks a critical hit and a fumble, and prints the dice breakdown. This class only
 * finds the roll node inside the answer and hands it over.
 *
 * <p>One roll answer is not a dice result. A table draw carries the drawn rows next to the
 * total, and the total alone says nothing. {@link TableDrawRenderer} therefore takes that
 * shape. See {@link TableDrawRenderer#isDraw}.
 */
public final class RollRenderer {

    private RollRenderer() {}

    /**
     * Renders a roll answer.
     *
     * @param node   the relay answer, or the roll node inside it
     * @param title  the heading, or null to let the formatter use the flavor text
     * @param roller the name above the heading, or null. A table draw reads it as the name
     *               of the table
     */
    public static RenderResult render(JsonNode node, String title, String roller) {
        JsonNode roll = rollNode(node);
        if (TableDrawRenderer.isDraw(roll)) {
            return TableDrawRenderer.render(roll, title, roller);
        }
        // A spell, an item or a feature answers with the name of the ability, the attack or
        // check roll when it has one, and its damage rolls.
        String ability = roll == null ? "" : roll.path("ability").asText("");
        JsonNode damage = roll == null ? null : roll.path("damageRolls");
        boolean hasDamage = damage != null && damage.isArray() && !damage.isEmpty();
        if (!RollFormatter.hasRoll(roll)) {
            if (hasDamage) {
                return RenderResult.of(withDamage(RollFormatter.formatRoll(damage.get(0),
                    (ability.isBlank() ? "Damage" : ability + " damage"), roller), damage, 1));
            }
            if (!ability.isBlank()) {
                return RenderResult.of(EmbedFactory.success(ability,
                    "Used **" + ability + "**. Its card is in the Foundry chat."));
            }
            // A death save above 0 HP and a use with no attack answer with no roll. A roll
            // card would show the formula "?" and the total 0, which reads as a roll of 0.
            // The success flag is on the outer answer, and the message can be on either.
            JsonNode status = node != null && node.has("success") ? node : roll;
            return StatusRenderer.render(status, title == null || title.isBlank() ? "Done" : title);
        }
        MessageEmbed embed = RollFormatter.formatRoll(roll, ability.isBlank() ? title : ability, roller);
        return RenderResult.of(hasDamage ? withDamage(embed, damage, 0) : embed);
    }

    /** The longest formula of one damage field. */
    private static final int MAX_DAMAGE_FORMULA = 500;

    /** Adds one field for each damage roll from {@code from} on, while the embed has room. */
    private static MessageEmbed withDamage(MessageEmbed embed, JsonNode damage, int from) {
        EmbedBuilder eb = new EmbedBuilder(embed);
        for (int i = from; i < damage.size(); i++) {
            JsonNode d = damage.get(i);
            String type = d.path("type").asText("");
            String formula = EmbedLimits.trim(d.path("formula").asText("?"), MAX_DAMAGE_FORMULA);
            if (!EmbedLimits.addField(eb, type.isBlank() ? "Damage" : "Damage (" + type + ")",
                    "**" + formula + "** = **" + d.path("total").asInt(0) + "**", false)) {
                break;
            }
        }
        return EmbedLimits.seal(eb);
    }

    /**
     * Finds the roll inside an answer.
     *
     * <p>The relay wraps a roll in {@code data} on some routes and in {@code result} on
     * others. The formatter itself unwraps a {@code roll} child, so this method stops one
     * level above that.
     */
    public static JsonNode rollNode(JsonNode node) {
        if (node == null) {
            return null;
        }
        for (String key : new String[] {"data", "result"}) {
            JsonNode child = node.get(key);
            if (child != null && child.isObject()) {
                return child;
            }
        }
        return node;
    }
}
