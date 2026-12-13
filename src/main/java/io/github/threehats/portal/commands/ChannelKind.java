package io.github.threehats.portal.commands;

import io.github.threehats.portal.persistence.GuildConfig;

import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The five Discord channels that the live stream writes to. The channel picker, the status
 * card, the answer to a new channel and the refusal of the stream all read their names here.
 */
enum ChannelKind {
    ROLL("roll", "Rolls", guild -> guild.rollChannelId, (guild, id) -> guild.rollChannelId = id,
        "The bot will send the rolls to <#%s>."),
    CHAT("chat", "Foundry chat", guild -> guild.chatChannelId, (guild, id) -> guild.chatChannelId = id,
        "The bot will send Foundry chat to <#%s>."),
    ENCOUNTER("encounter", "Encounter tracker", guild -> guild.encounterChannelId, (guild, id) -> guild.encounterChannelId = id,
        "The bot will post the encounter tracker to <#%s>."),
    SCENE("scene", "Scene changes", guild -> guild.sceneChannelId, (guild, id) -> guild.sceneChannelId = id,
        "The bot will announce scene changes in <#%s>. The image shows the vision of the party. "
            + "When no player token is on the scene, the bot posts only the scene name."),
    ACTOR("actor", "Character sheets", guild -> guild.actorChannelId, (guild, id) -> guild.actorChannelId = id,
        "The bot will keep live character sheets in <#%s>.\n"
            + "To appear here, a player chooses an active character with `/sheet` → Switch character.");

    /** The part of the picker id after {@code settings:chan:}. */
    final String key;
    final String label;
    private final Function<GuildConfig, String> channelId;
    private final BiConsumer<GuildConfig, String> store;
    private final String confirmation;

    ChannelKind(String key, String label, Function<GuildConfig, String> channelId,
                BiConsumer<GuildConfig, String> store, String confirmation) {
        this.key = key;
        this.label = label;
        this.channelId = channelId;
        this.store = store;
        this.confirmation = confirmation;
    }

    /** The kind whose picker id ends with this key, or null. */
    static ChannelKind byKey(String key) {
        return Arrays.stream(values()).filter(kind -> kind.key.equals(key)).findFirst().orElse(null);
    }

    void store(GuildConfig guild, String id) {
        store.accept(guild, id);
    }

    String confirmationTitle() {
        return label + " channel set";
    }

    String confirmation(String id) {
        return confirmation.formatted(id);
    }

    /** The channel id that the guild stores for this kind, or null when none is set. */
    String channelId(GuildConfig guild) {
        String id = channelId.apply(guild);
        return id == null || id.isBlank() ? null : id;
    }

    /** True when the guild has at least one channel for the stream. */
    static boolean anySet(GuildConfig guild) {
        return Arrays.stream(values()).anyMatch(kind -> kind.channelId(guild) != null);
    }

    /** The five names as one list for a sentence: "Rolls, Foundry chat, ... or Character sheets". */
    static String names() {
        String all = Arrays.stream(values()).map(kind -> kind.label).collect(Collectors.joining(", "));
        int last = all.lastIndexOf(", ");
        return all.substring(0, last) + " or " + all.substring(last + 2);
    }
}
