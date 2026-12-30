package io.github.threehats.portal.commands;

import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Emojis;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.service.GuildContextService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.EmbedBuilder;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The {@code /help} card. It follows the state of the server and of the user: a server with no
 * relay gets the setup step, a user with no link gets {@code /link} first, and a linked user
 * gets the command list.
 */
@ApplicationScoped
public class HelpCommands {

    static final String TITLE = "Discord Foundry VTT Portal";

    static final String LINK_FIRST = "Step 1: run `/link` and choose your Foundry user.";

    static final String INTRO = "This bot connects this Discord server to a Foundry VTT world. "
        + "Each command opens buttons and menus for one part of the game.";

    /** One line of the command list. */
    record Line(String command, String text) {}

    static final List<Line> COMMANDS = List.of(
        new Line("/link", "Links your Discord account to your Foundry user. Run it with no user "
            + "to see or remove your link."),
        new Line("/switch-world", "Choose an active world for your commands here and see your characters. "
            + "Other players keep their current world."),
        new Line("/do", "Type a few letters and choose an action. The list holds every action "
            + "that you can use. Example: `/do skill check`. Each command below has the same "
            + "`action:` option for its own actions, as in `/settings action:channels`."),
        new Line("/sheet", "Your character: the sections of the sheet, checks and saves, spells, "
            + "items, effects, rests and hit points. Switch character chooses another one."),
        new Line("/encounter", "The encounter. The GM starts it, moves the turns and ends it, and "
            + "opens a combatant to change its hit points or initiative. Each player can target "
            + "tokens."),
        new Line("/party", "The party roster with hit points and conditions. The GM grants "
            + "currency and experience, edits a member, asks for rolls and sends prompts."),
        new Line("/world", "Scenes, playlists, macros, journals, files and the world time. Also "
            + "compendiums, search and pause. View the scene sends the map as an image."),
        new Line("/chat", "Send a message or a whisper, and read the chat history. The GM can "
            + "also announce, export and clear the chat log."),
        new Line("/roll", "`/roll formula:2d6+3` rolls the dice at once. `/roll` with no formula "
            + "opens the dice and the rollable tables."),
        new Line("/settings", "A server admin connects the relay, chooses the world, sets the "
            + "channels and turns on streaming. A GM links the players to their Foundry users."));

    @Inject GuildContextService guildCtx;

    public void handle(BotInteraction event) {
        event.deferReply(true).queue();
        EmbedBuilder eb = EmbedFactory.base(TITLE, EmbedFactory.COLOR_NORMAL);
        String step = guildCtx.firstMissingStep(event).orElse(null);
        if (Texts.NO_RELAY.equals(step)) {
            eb.setDescription(guildCtx.isServerAdmin(event) ? Texts.NO_RELAY : Texts.NO_RELAY_ASK_ADMIN);
        } else if (Texts.NO_WORLD.equals(step)) {
            eb.setDescription(Texts.NO_WORLD);
        } else {
            if (Texts.NO_LINK.equals(step)) step = LINK_FIRST;
            eb.setDescription(step == null ? INTRO : "**" + step + "**\n\n" + INTRO);
            COMMANDS.forEach(line -> eb.addField(line.command(), line.text(), false));
        }
        eb.addField("Icons", credits(), false);
        event.getHook().sendMessageEmbeds(eb.build()).queue();
    }

    /**
     * The icon credit. The CC BY 3.0 license of game-icons.net asks for it. Thus the bot
     * shows it where every player can read it. ATTRIBUTION.md names each artist per icon.
     */
    private String credits() {
        Set<String> authors = new TreeSet<>();
        for (Emojis.IconDef def : Emojis.catalog().values()) {
            // The die faces are generated, so they have no author.
            if (def.author() != null && !def.author().isBlank()) authors.add(def.author());
        }
        return "Icons by " + String.join(", ", authors)
            + " from [game-icons.net](https://game-icons.net), under "
            + "[CC BY 3.0](https://creativecommons.org/licenses/by/3.0/). Recolored and resized.";
    }
}
