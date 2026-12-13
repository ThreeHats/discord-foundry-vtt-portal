package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The Discord DM for one Foundry whisper.
 *
 * <p>Many whispers are not for a reader in Discord. The module whispers its routine notices to
 * the GMs, the link card and its code to the users of a link, and dnd5e whispers request cards
 * whose only content is a button in Foundry. The DM of such a whisper gives nothing to read,
 * thus the bot sends none. A whispered roll shows its formula, dice and total, because the
 * Foundry text of a roll is only the total.
 */
public final class WhisperDm {

    /** The id of the REST API module, the key of its chat message flags. */
    static final String MODULE_ID = "foundry-rest-api";

    /**
     * The module notices that the bot does not send as a DM. They come often: each macro that
     * the bot runs and each relay reconnect. The other kinds, for example a sensitive setting
     * change or an execute-js run, are rare security alerts, thus they go to the GM as a DM.
     */
    static final Set<String> ROUTINE_NOTICES = Set.of("macro-execute", "relay-connect", "relay-disconnect");

    /** The bot writes this text in each link card. See LinkVerificationService. */
    static final String LINK_CARD_TEXT = "wants to link to this Foundry user";

    /** A class attribute that names the request card of dnd5e. */
    private static final Pattern REQUEST_CARD =
        Pattern.compile("class\\s*=\\s*[\"'][^\"'<>]*request-card", Pattern.CASE_INSENSITIVE);

    /** The longest sender name of the first line. A longer name can push the DM above the Discord limit. */
    static final int MAX_SENDER = 80;

    private WhisperDm() {}

    /**
     * The text and the optional roll card of a DM.
     *
     * @param text  the first line, with the sender
     * @param embed the roll card, or null
     */
    public record Dm(String text, MessageEmbed embed) {}

    /** The DM for a whispered chat message, or empty when the whisper needs none. */
    public static Optional<Dm> of(JsonNode msg) {
        String content = msg.path("content").asText("");
        JsonNode moduleFlags = msg.path("flags").path(MODULE_ID);
        if (ROUTINE_NOTICES.contains(moduleFlags.path("notice").asText(""))) return Optional.empty();
        if (moduleFlags.has("playerPromptResponse")) return Optional.empty();
        if (moduleFlags.has("playerPrompt") && content.contains(LINK_CARD_TEXT)) return Optional.empty();
        // A dnd5e request card holds buttons that work only in Foundry. The test reads the
        // class of an element, because a player can write the words in a normal whisper.
        if (REQUEST_CARD.matcher(content).find()) return Optional.empty();

        String sender = Markdown.escape(EmbedFactory.cut(sender(msg), MAX_SENDER));
        JsonNode rolls = msg.path("rolls");
        if (rolls.isArray() && !rolls.isEmpty() && rolls.get(0).isObject()) {
            JsonNode roll = rolls.get(0);
            String flavor = msg.path("flavor").asText("");
            String title = flavor.isBlank() ? roll.path("formula").asText("Roll") : FoundryHtml.toPlainLine(flavor, 200);
            return Optional.of(new Dm("*" + sender + " whispers a roll to you*",
                RollFormatter.formatRoll(roll, title, null)));
        }

        if (moduleFlags.has("playerPrompt")) {
            String question = moduleFlags.path("playerPrompt").path("question").asText("");
            if (!question.isBlank()) {
                return Optional.of(new Dm("*" + sender + " asks you:* "
                    + FoundryHtml.toPlainLine(question, 1500) + "\nAnswer on the card in Foundry.", null));
            }
        }

        String prefix = "*" + sender + " whispers to you:* ";
        String body = FoundryHtml.toMarkdown(content, FoundryHtml.MESSAGE_LIMIT - prefix.length());
        if (body.isBlank()) return Optional.empty();
        return Optional.of(new Dm(prefix + body, null));
    }

    private static String sender(JsonNode msg) {
        String alias = msg.path("speaker").path("alias").asText("");
        if (!alias.isBlank()) return alias;
        return msg.path("author").path("name").asText("Unknown");
    }
}
