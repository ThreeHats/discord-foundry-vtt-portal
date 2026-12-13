package io.github.threehats.portal.commands;

import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotOption;
import io.github.threehats.portal.menu.CapabilitySearch;
import io.github.threehats.portal.menu.MenuAction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.service.GuildContextService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.List;
import java.util.Optional;

/**
 * The {@code /do} command: one command that reaches every action.
 *
 * <p>The hubs are the map of the bot. This command is the shortcut. The user types a few
 * letters, Discord shows the matching actions with the hub and the group that hold them,
 * and the chosen action opens with no hub screen and no group screen in the way.
 *
 * <p>The list comes from {@link HubNavigation#actions}: the relay capabilities that the menu
 * shows, and the controls that the hubs run themselves, such as Set channels and Next turn.
 * A user therefore reads exactly the actions that the menu shows them: nothing above their
 * access level, nothing the relay key has no scope for, and nothing the world system does
 * not carry.
 *
 * <p>Discord gives an autocomplete request 3 seconds. {@link #suggest} therefore reads only
 * the registry, the guild row and the stored world system id. It sends no relay request.
 */
@ApplicationScoped
public class DoCommand {

    /** The one option of the command. It carries the autocomplete list. */
    public static final String OPTION = "action";

    @Inject GuildContextService guildCtx;
    @Inject GuildConfigRepository guilds;
    @Inject HubNavigation hubs;

    /**
     * The autocomplete list for what the user typed so far.
     *
     * <p>The method answers from memory and from one guild row. An empty answer is correct
     * and normal: a server with no relay has no actions to offer yet.
     *
     * @param guildId       the Discord server, or null outside a server
     * @param discordUserId the user who types the text
     * @param serverAdmin   true when the user holds the Discord Manage Server permission
     * @param typed         the text so far, which can be empty
     */
    public List<CapabilitySearch.Suggestion> suggest(String guildId, String discordUserId,
                                                     boolean serverAdmin, String typed) {
        if (guildId == null) {
            return List.of();
        }
        Optional<GuildConfig> guild = guilds.findByGuildId(guildId);
        if (guild.isEmpty()) {
            return List.of();
        }
        MenuContext ctx = hubs.quickContext(guild.get(), discordUserId, serverAdmin);
        return CapabilitySearch.rank(hubs.actions(ctx), typed, CapabilitySearch.MAX_CHOICES);
    }

    /**
     * Opens the chosen action.
     *
     * <p>Discord sends the id when the user picks a row of the list, and the raw text when
     * the user types their own and presses enter. Both arrive here, and
     * {@link CapabilitySearch#best} reads either one.
     */
    public void handle(BotInteraction event) {
        Optional<GuildConfig> found = guildCtx.resolve(event);
        if (found.isEmpty()) {
            return;
        }
        GuildConfig guild = found.get();
        BotOption option = event.getOption(OPTION);
        String typed = option == null ? null : option.getAsString();

        // The context waits for no relay call. On a cold store the world system id is not
        // known, and the list then hides no action of a different game system.
        MenuContext ctx = hubs.context(event, guild);
        List<MenuAction> all = hubs.actions(ctx);
        MenuAction chosen = CapabilitySearch.best(all, typed);
        if (chosen == null) {
            event.deferReply(true).queue();
            MenuAction gmOnly = hubs.gmOnlyMatch(ctx, null, typed);
            event.getHook().editOriginal(List.of(), gmOnly != null
                ? EmbedFactory.error("Not a GM", Texts.notGm(gmOnly.label()))
                : noMatch(all, typed)).queue();
            return;
        }
        hubs.run(event, guild, ctx, chosen);
    }

    static MessageEmbed noMatch(List<MenuAction> all, String typed) {
        String text = typed == null || typed.isBlank() ? "" : "`" + HubNavigation.echo(typed) + "`";
        return HubNavigation.noMatch("No action matches " + text,
                "Type a word such as `roll`, `heal`, `scene` or `chat`, and choose a row of "
                        + "the list that Discord shows.",
                CapabilitySearch.rank(all, typed, 5));
    }
}
