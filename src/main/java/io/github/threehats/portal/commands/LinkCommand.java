package io.github.threehats.portal.commands;

import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotGuild;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotOption;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.menu.CapabilitySearch;
import io.github.threehats.portal.menu.Picker;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkVerificationService;
import io.github.threehats.portal.service.LinkVerificationService.FoundryUser;
import io.github.threehats.portal.service.LinkVerificationService.Outcome;
import io.github.threehats.portal.service.LinkVerificationService.Result;
import io.github.threehats.portal.service.LinkVerificationService.Start;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.selections.SelectMenu;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * {@code /link}: links the Discord user to a Foundry user with a code that the user types in
 * Foundry. See {@link LinkVerificationService}. With no user, it shows the current link and a
 * button that removes it. A new link replaces the old one only when the new code is correct.
 *
 * <p>The "Relay connected" message carries {@link #pairButton}. With no world online at the
 * approval, the "World connected" message carries it. It opens a select of the Foundry users
 * with role 3 or 4. The member who paired the relay gets the pairing link from
 * that select with no code. Every other member gets the code, as with {@code /link}.
 */
@ApplicationScoped
public class LinkCommand {

    private static final Logger log = Logger.getLogger(LinkCommand.class);

    /** The option that names the Foundry user. It carries the autocomplete list. */
    public static final String USER_OPTION = "user";

    /** The button that removes the link of the user who clicks it. */
    public static final String REMOVE = "link:remove";

    /**
     * The button on the "Relay connected" message, and the select that it opens. The guild id
     * follows the prefix, because the message can reach the admin as a direct message.
     */
    public static final String PAIR = "link:pair:";
    public static final String PICK = "link:pick:";

    /** The answer of {@code /link} and of Remove to a member with no link in this world. */
    private static final String NO_LINK = Texts.NO_LINK_HERE + " Run `/link` and choose your Foundry user.";

    /** Discord closes an autocomplete request after 3 seconds. */
    private static final long SUGGEST_BUDGET_MS = 2000;

    @Inject GuildContextService guildCtx;
    @Inject GuildConfigRepository guilds;
    @Inject LinkVerificationService verification;
    @Inject UserMappingRepository userMappings;
    @Inject FoundryCoreClient core;

    public void handle(BotInteraction event) {
        Optional<GuildConfig> found = guildCtx.resolve(event);
        if (found.isEmpty()) {
            return;
        }
        GuildConfig guild = found.get();
        event.deferReply(true).queue();
        BotHook hook = event.getHook();
        if (guild.clientId == null || guild.clientId.isBlank()) {
            hook.sendMessageEmbeds(EmbedFactory.error("No world", Texts.NO_WORLD)).queue();
            return;
        }

        BotOption option = event.getOption(USER_OPTION);
        String typed = option == null ? null : option.getAsString();
        if (typed == null || typed.isBlank()) {
            showLink(hook, guild, GuildContextService.discordUserId(event));
            return;
        }
        Optional<FoundryUser> target;
        try {
            target = verification.findUser(guild, typed);
        } catch (RelayException e) {
            log.warnf("Link: user list read failed for guild %s: %s", guild.guildId, e.getMessage());
            hook.sendMessageEmbeds(EmbedFactory.error("Foundry is not reachable",
                Texts.FOUNDRY_UNREACHABLE)).queue();
            return;
        }
        if (target.isEmpty()) {
            hook.sendMessageEmbeds(EmbedFactory.error("Unknown Foundry user",
                "Choose your Foundry user from the list.")).queue();
            return;
        }

        String discordName = event.getMember() != null
            ? event.getMember().getEffectiveName()
            : event.getUser().getName();
        startCodeLink(hook, guild, event.getUser().getId(), discordName, event.getUser().getName(), target.get());
    }

    /** Sends the prompt to Foundry, shows the code to the user and reports the outcome. */
    private void startCodeLink(BotHook hook, GuildConfig guild, String discordUserId, String discordName,
                               String discordUsername, FoundryUser user) {
        Start start = verification.start(guild, discordUserId, discordName, discordUsername, user);
        if (!start.started()) {
            hook.sendEphemeral(EmbedFactory.error("Link not started", start.refusal()));
            return;
        }
        hook.sendEphemeral(EmbedFactory.base("Type this code in Foundry", EmbedFactory.COLOR_NORMAL)
            .setDescription(codeText(start.pending().code(), user.name())).build());
        verification.watch(start.pending(), outcome -> report(hook, outcome));
    }

    static String codeText(String code, String foundryUserName) {
        return "Your code: `" + code + "`\n\n"
            + "In Foundry, as **" + foundryUserName + "**, open the chat log. A card from Discord "
            + "asks for this code. Type it in the card. The code expires in "
            + LinkVerificationService.PROMPT_TIMEOUT_SECONDS / 60 + " minutes. Show it to nobody. "
            + "The code proves that you control this Foundry user.";
    }

    /** The button of the "Relay connected" and "World connected" messages. */
    public static Button pairButton(String guildId) {
        return Button.primary(PAIR + guildId, "Link your Foundry user");
    }

    /**
     * Shows the Foundry users with role 3 or 4 in a select. A select holds at most 25 rows. A
     * user that is not in the list can still link with {@code /link}.
     */
    public void handlePair(BotButtonInteraction event) {
        event.deferEdit();
        BotHook hook = event.getHook();
        Optional<GuildConfig> guild = linkGuild(event.getComponentId(), PAIR, event.getGuild(), hook);
        if (guild.isEmpty()) return;
        List<FoundryUser> gms;
        try {
            gms = verification.users(guild.get()).stream()
                .filter(u -> u.role() >= CallerLink.ASSISTANT_GM)
                .sorted(Comparator.comparing(FoundryUser::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        } catch (RelayException e) {
            log.warnf("Link: user list read failed for guild %s: %s", guild.get().guildId, e.getMessage());
            hook.sendEphemeral(EmbedFactory.error("Foundry is not reachable",
                Texts.FOUNDRY_UNREACHABLE));
            return;
        }
        if (gms.isEmpty()) {
            hook.sendEphemeral(EmbedFactory.error("No GM users",
                "The world has no Foundry user with the Assistant GM or Game Master role. Run "
                    + "`/link` and choose your Foundry user."));
            return;
        }
        hook.sendMessageEmbeds(EmbedFactory.base("Link your Foundry user", EmbedFactory.COLOR_NORMAL)
                .setDescription("Choose your Foundry user. The list shows only the Assistant GM "
                    + "and Game Master roles.").build())
            .addComponents(ActionRow.of(userSelect(PICK + guild.get().guildId, "Choose your Foundry user…", gms)))
            .setEphemeral(true)
            .queue();
    }

    /** A select of Foundry users, with the role as the description. It shows the first 25. */
    static StringSelectMenu userSelect(String id, String placeholder, List<FoundryUser> users) {
        StringSelectMenu.Builder select = StringSelectMenu.create(id).setPlaceholder(placeholder);
        for (FoundryUser user : users.subList(0, Math.min(users.size(), SelectMenu.OPTIONS_MAX_AMOUNT))) {
            select.addOptions(SelectOption.of(Picker.trim(user.name()), user.id())
                .withDescription(CallerLink.roleName(user.role())));
        }
        return select.build();
    }

    /**
     * Links the member to the chosen Foundry user: with no code for the member who paired the
     * relay while the pairing link is open, with the code for everyone else.
     */
    public void handlePick(BotSelectInteraction event) {
        event.deferEdit();
        BotHook hook = event.getHook();
        Optional<GuildConfig> guild = linkGuild(event.getComponentId(), PICK, event.getGuild(), hook);
        if (guild.isEmpty() || event.getValues().isEmpty() || event.getUser() == null) return;
        String discordUserId = event.getUser().getId();
        String foundryUserId = event.getValues().get(0);
        if (verification.pairingLinkOpen(guild.get(), discordUserId)) {
            report(hook, verification.pairingLink(guild.get(), discordUserId, foundryUserId));
            return;
        }
        Optional<FoundryUser> target;
        try {
            target = verification.findUser(guild.get(), foundryUserId);
        } catch (RelayException e) {
            log.warnf("Link: user list read failed for guild %s: %s", guild.get().guildId, e.getMessage());
            hook.sendEphemeral(EmbedFactory.error("Foundry is not reachable",
                Texts.FOUNDRY_UNREACHABLE));
            return;
        }
        if (target.isEmpty()) {
            hook.sendEphemeral(EmbedFactory.error("Unknown Foundry user",
                "The Foundry user is not in the world any more."));
            return;
        }
        String username = event.getUser().getName();
        String discordName = event.getMember() != null ? event.getMember().getEffectiveName() : username;
        startCodeLink(hook, guild.get(), discordUserId, discordName, username, target.get());
    }

    /**
     * The guild of a link component, when it has a world. The id names the guild. A click in a
     * guild must come from that guild.
     */
    private Optional<GuildConfig> linkGuild(String componentId, String prefix, BotGuild clickedIn, BotHook hook) {
        String guildId = componentId.substring(prefix.length());
        if (clickedIn != null && !clickedIn.getId().equals(guildId)) return Optional.empty();
        Optional<GuildConfig> guild = guilds.findByGuildId(guildId)
            .filter(g -> g.clientId != null && !g.clientId.isBlank());
        if (guild.isEmpty()) {
            hook.sendEphemeral(EmbedFactory.error("No world", Texts.NO_WORLD));
        }
        return guild;
    }

    private void showLink(BotHook hook, GuildConfig guild, String discordUserId) {
        Optional<UserMapping> link = userMappings.findVerified(guild.guildId, guild.clientId, discordUserId);
        if (link.isEmpty()) {
            hook.sendMessageEmbeds(EmbedFactory.base("No link", EmbedFactory.COLOR_NORMAL)
                .setDescription(NO_LINK).build()).queue();
            return;
        }
        UserMapping mapping = link.get();
        String method = switch (mapping.method) {
            case CODE -> "Code typed in Foundry";
            case GM -> "Made by the GM <@" + mapping.linkedBy + ">";
            case PAIRING -> "Linked at pairing";
        };
        EmbedBuilder embed = EmbedFactory.base("Your link", EmbedFactory.COLOR_NORMAL)
            .setDescription(guildCtx.linkedUserGone(guild, discordUserId, true) ? Texts.USER_GONE
                : "Run `/link` with a user to change the link. The old link stays until "
                    + "the new code is correct.");
        EmbedFactory.addField(embed, "Foundry user",
            mapping.foundryUserName == null ? mapping.foundryUserId : mapping.foundryUserName, true);
        EmbedFactory.addField(embed, "World",
            SetupCommands.findClient(core, guild).map(SetupCommands::worldName).orElse(guild.clientId), true);
        EmbedFactory.addField(embed, "Method", method, true);
        hook.sendMessageEmbeds(embed.build())
            .addComponents(ActionRow.of(Button.danger(REMOVE, "Remove")))
            .queue();
    }

    /** Removes the link of the user who clicks, in the current world only. */
    public void handleButton(BotButtonInteraction event) {
        if (!REMOVE.equals(event.getComponentId())) return;
        event.deferEdit();
        BotHook hook = event.getHook();
        Optional<GuildConfig> guild = event.getGuild() == null ? Optional.empty()
            : guilds.findByGuildId(event.getGuild().getId());
        String discordUserId = event.getUser() == null ? null : event.getUser().getId();
        boolean removed = guild.isPresent() && discordUserId != null
            && guild.get().clientId != null && !guild.get().clientId.isBlank()
            && guildCtx.unlink(guild.get(), discordUserId);
        if (removed) {
            hook.sendEphemeral(EmbedFactory.success("Link removed",
                Texts.NO_LINK_HERE));
        } else {
            hook.sendEphemeral(EmbedFactory.error("No link", NO_LINK));
        }
    }

    private static void report(BotHook hook, Outcome outcome) {
        try {
            if (outcome.result() == Result.LINKED) {
                hook.sendEphemeral(EmbedFactory.success("Linked", outcome.message()));
            } else {
                hook.sendEphemeral(EmbedFactory.error("Link failed", outcome.message()));
            }
        } catch (Exception e) {
            log.warnf("Link: the interaction hook is gone: %s", e.getMessage());
        }
    }

    /**
     * The Foundry users whose name holds the typed text.
     *
     * <p>The list comes from a copy that is at most 60 seconds old. When the copy is missing,
     * the bot reads it from the relay, and waits at most 2 seconds. A slower read gives an
     * empty list this time, and fills the copy for the next request.
     */
    public List<CapabilitySearch.Suggestion> suggest(String guildId, String typed) {
        if (guildId == null) {
            return List.of();
        }
        Optional<GuildConfig> found = guilds.findByGuildId(guildId);
        if (found.isEmpty() || found.get().clientId == null || found.get().clientId.isBlank()) {
            return List.of();
        }
        GuildConfig guild = found.get();
        List<FoundryUser> users;
        try {
            users = CompletableFuture.supplyAsync(() -> verification.users(guild))
                .get(SUGGEST_BUDGET_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return List.of();
        } catch (Exception e) {
            log.debugf("Link: user list read failed for guild %s: %s", guildId, e.getMessage());
            return List.of();
        }
        String needle = typed == null ? "" : typed.trim().toLowerCase(Locale.ROOT);
        List<CapabilitySearch.Suggestion> out = new ArrayList<>();
        for (FoundryUser user : users) {
            if (!needle.isEmpty() && !user.name().toLowerCase(Locale.ROOT).contains(needle)) continue;
            boolean shared = users.stream().filter(u -> u.name().equalsIgnoreCase(user.name())).count() > 1;
            String label = shared ? user.name() + " (" + user.id() + ")" : user.name();
            out.add(new CapabilitySearch.Suggestion(label, user.id()));
            if (out.size() >= CapabilitySearch.MAX_CHOICES) break;
        }
        return out;
    }
}
