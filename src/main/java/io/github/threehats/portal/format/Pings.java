package io.github.threehats.portal.format;

import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.utils.messages.MessageRequest;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Objects;

/**
 * Controls who gets a ping from a message that holds Foundry text.
 *
 * An actor, effect or scene name comes from Foundry. Any user with edit access in the world
 * can type {@code <@id>} or {@code @everyone} into it. Thus such a message permits no mention
 * type. It names each Discord user that can get a ping, and only a verified link of the guild.
 */
public final class Pings {

    private static final EnumSet<Message.MentionType> NONE = EnumSet.noneOf(Message.MentionType.class);

    private Pings() {}

    /** The mention text for one Discord user. */
    public static String mention(String discordUserId) {
        return "<@" + discordUserId + ">";
    }

    /**
     * Sets the allowed mentions of {@code request}: no mention type, and a ping only for each
     * Discord user in {@code linkedUserIds}. The method ignores a null id. Each caller gives
     * only the ids of verified links.
     */
    public static <R extends MessageRequest<R>> R onlyLinked(R request, String... linkedUserIds) {
        String[] ids = Arrays.stream(linkedUserIds).filter(Objects::nonNull).toArray(String[]::new);
        R quiet = request.setAllowedMentions(NONE);
        return ids.length == 0 ? quiet : quiet.mentionUsers(ids);
    }
}
