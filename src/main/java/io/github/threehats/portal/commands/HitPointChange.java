package io.github.threehats.portal.commands;

import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

/**
 * The Damage / Heal form of a card, and the change that it sends.
 *
 * <p>The combatant card of {@code /encounter} and the member card of {@code /party} share the
 * form: one field, a positive number heals and a negative number damages. The Heal and Damage
 * forms of {@code /sheet} use the number reader and the change. Each form that takes a whole
 * number can use the number reader.
 */
final class HitPointChange {

    static final String TITLE = "Damage / Heal";
    static final String FIELD = "amount";
    static final String NOT_WHOLE = "The amount needs a whole number.";
    static final String NOT_NEGATIVE = "Give a number of 0 or more.";

    private static final String HP = "system.attributes.hp.value";

    private HitPointChange() {}

    static Modal form(String modalId) {
        return Modal.create(modalId, TITLE)
            .addComponents(Modals.field(FIELD, "Amount", TextInputStyle.SHORT, true, 6)
                .withDescription("A positive number heals, a negative number damages. Example: -7"))
            .build();
    }

    /** The whole number in a form field, or null when the text is not one. A leading plus is allowed. */
    static Integer wholeNumber(String text) {
        if (text == null) return null;
        try {
            return Integer.parseInt(text.strip().replaceFirst("^\\+", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Heals the actor by a positive amount, or damages it by a negative one. */
    static void apply(FoundryCoreClient core, GuildConfig guild, String actorUuid, int amount, String userId) {
        if (amount >= 0) {
            core.increase(guild, actorUuid, HP, amount, userId);
        } else {
            core.decrease(guild, actorUuid, HP, -amount, userId);
        }
    }
}
