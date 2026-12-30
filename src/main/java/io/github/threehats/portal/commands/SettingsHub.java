package io.github.threehats.portal.commands;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.interaction.ComponentView;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.InteractionWorld;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryServers;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkVerificationService.FoundryUser;
import io.github.threehats.portal.service.LinkVerificationService.Outcome;
import io.github.threehats.portal.service.LinkVerificationService.Result;
import io.github.threehats.portal.service.LinkVerificationService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.selections.EntitySelectMenu.SelectTarget;
import net.dv8tion.jda.api.components.selections.EntitySelectMenu;
import net.dv8tion.jda.api.components.selections.SelectMenu;
import net.dv8tion.jda.api.components.separator.Separator;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.ChannelType;
import net.dv8tion.jda.api.modals.Modal;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * The {@code /settings} hub, as a private message: the status of the server, its settings and
 * player management. The user chooses channels and players from the entity selects of Discord
 * and types no channel mention and no user id. Modals collect the free text and the numbers.
 *
 * <p>The panel is the status. One card shows the relay, the world, the channels, the switches
 * and the linked members, and its buttons change them. The panel stays on its own controls and
 * does not run on the menu engine. It is the only way to pair a relay, so it must open on a
 * server that has no relay row yet, and the engine needs that row before it can read the
 * capability list.
 *
 * <p>{@link #ACTIONS} declares the controls. {@link HubNavigation} reads the same list for
 * {@code /do} and for {@code /settings action:}, so each button of the panel is also an
 * action that a search finds.
 *
 * <p>Two kinds of user open it. A server admin (Manage Server) gets the pairing and the bot
 * settings, with no link. A Foundry GM (a code link to role 3 or 4) gets Manage players. Every
 * control tests the right one again here, and the methods of {@link SetupCommands} that it
 * calls test nothing. A component id comes back from the client and a user can replay one,
 * thus the panel is not the boundary.
 */
@ApplicationScoped
public class SettingsHub implements HubNavigation.HubLocal {

    private static final Logger log = Logger.getLogger(SettingsHub.class);

    static final String CHANNELS = "settings:channels";
    static final String PLAYERS = "settings:players";
    static final String WORLD = "settings:world";
    static final String CONNECT = "settings:connect";
    static final String STREAMING = "settings:streaming";
    static final String HP_ALERT = "settings:hpalert";
    static final String WHISPER_SYNC = "settings:whispersync";
    static final String HP_ALERT_RANGE = "The percent needs a whole number from 0 to 100.";

    /** The length of the {@code relay_url} column. A longer URL cannot be stored after the approval. */
    static final int RELAY_URL_MAX = 512;

    /** The channel select of one {@link ChannelKind}. The id ends with its key. */
    static final String CHANNEL = "settings:chan:";

    /** The Foundry user select of a GM link. The id ends with the Discord member id. */
    static final String LINK_USER = "settings:plinkuser:";

    /**
     * The controls of this hub, in the order that the panel draws them.
     *
     * <p>Manage players needs a Foundry GM. Every other entry is a bot setting and needs the
     * Discord Manage Server permission. {@link #runLocal} tests the level again on every run.
     */
    public static final List<LocalAction> ACTIONS = List.of(
        admin(CONNECT, "Server", "Connect to relay",
            "Pairs this server with a relay and asks the relay for a key."),
        admin(WORLD, "Server", "Choose world",
            "Chooses which connected Foundry world this server talks to."),
        admin(CHANNELS, "Server", "Set channels",
            "Chooses the Discord channel for the rolls, the chat, the encounter, the scenes and the sheets."),
        new LocalAction(PLAYERS, MenuHub.SETTINGS, "Players", "Manage players", AccessLevel.GM,
            "Links a Discord member to a Foundry user, or removes the link."),
        admin(STREAMING, "Streaming", "Streaming",
            "Starts or stops the live stream of the world events into the Discord channels."),
        admin(WHISPER_SYNC, "Streaming", "Whisper sync",
            "Starts or stops the copy of each Foundry whisper to its recipient as a Discord DM."),
        admin(HP_ALERT, "Streaming", "HP alert",
            "Sets the hit point percent below which the bot writes an alert."));

    private static LocalAction admin(String id, String group, String label, String summary) {
        return new LocalAction(id, MenuHub.SETTINGS, group, label, AccessLevel.ADMIN, summary);
    }

    @Inject InteractionWorld world;
    @Inject GuildContextService guildCtx;
    @Inject GuildConfigRepository guildConfigRepo;
    @Inject UserMappingRepository userMappingRepo;
    @Inject LinkVerificationService verification;
    @Inject SetupCommands setup;
    @Inject FoundryServers servers = FoundryServers.UNRESTRICTED;
    @Inject FoundryCoreClient coreClient;
    @Inject FoundryRelayClient relayClient;
    @Inject BotConfig botConfig;

    /**
     * Opens the panel.
     *
     * <p>The check is a guild and a server admin or a Foundry GM, not a paired relay. This
     * command is the only way to pair one, so a server with no relay row must still be able
     * to open it.
     */
    public void showPanel(BotInteraction event) {
        if (event.getGuild() == null) {
            event.replyPrivately(EmbedFactory.error("Server only", Texts.SERVER_ONLY));
            return;
        }
        boolean admin = guildCtx.isServerAdmin(event);
        boolean gm = guildCtx.isFoundryGm(event);
        if (!admin && !gm) {
            // A GM whose role the bot cannot read now is not told to be a GM.
            event.replyPrivately(guildCtx.foundryRoleUnknown(event)
                ? EmbedFactory.error("Role not known", Texts.roleUnknown(null))
                : EmbedFactory.error("Not allowed", "Only a server admin or a Foundry GM can open `/settings`."));
            return;
        }
        event.deferReply(true).queue();
        String guildId = event.getGuild().getId();
        Status status = admin ? status(guildId) : null;
        event.getHook().sendComponents(panel(status, admin, gm, WorldScope.categoryId(guildId))).setEphemeral(true).queue();
    }

    // ----------------------------------------------------------- declaration

    @Override
    public MenuHub hub() {
        return MenuHub.SETTINGS;
    }

    @Override
    public List<LocalAction> localActions() {
        return ACTIONS;
    }

    /**
     * Runs one control.
     *
     * <p>The same body answers a button of the panel and a {@code /do} or
     * {@code /settings action:} choice. A click gives an interaction that carries the
     * {@code deferEdit} and the {@code openModal} of the button, so the two paths cannot
     * drift apart.
     */
    @Override
    public boolean runLocal(BotInteraction event, String actionId) {
        if (!owns(actionId)) return false;
        // A settings action can also be reached from a personal /do search.
        if ("do".equals(event.getName())) world.useShared();
        // The panel already hid this control. This is the check that counts: an id comes back
        // from the client, and a user can send one that they never read.
        boolean allowed = PLAYERS.equals(actionId)
            ? guildCtx.requireFoundryGm(event)
            : guildCtx.requireServerAdmin(event);
        if (!allowed) return true;
        switch (actionId) {
            case CONNECT -> LocalModals.askOrButton(event, "Connect to relay",
                Modal.create(LocalModals.id(CONNECT, event), "Connect to relay")
                    .addComponents(Modals.prefilled("url", "Relay URL", botConfig.defaultRelayUrl(), RELAY_URL_MAX))
                    .build(), CONNECT);
            case HP_ALERT -> LocalModals.askOrButton(event, "HP alert",
                Modal.create(LocalModals.id(HP_ALERT, event), "HP alert")
                    .addComponents(Modals.field("percent", "Alert below % (0 = off)", TextInputStyle.SHORT, true, 3))
                    .build(), HP_ALERT);
            case WORLD -> {
                event.deferReply(true).queue();
                setup.chooseWorld(event.getGuild().getId(), GuildContextService.discordUserId(event),
                    event.getHook());
            }
            case STREAMING -> flip(event, setup::flipStreaming);
            case WHISPER_SYNC -> flip(event, setup::flipWhisperSync);
            case CHANNELS -> {
                event.deferReply(true).queue();
                showChannelPickers(event.getHook());
            }
            case PLAYERS -> {
                event.deferReply(true).queue();
                showPlayerPicker(event.getHook());
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    /** True when this hub declares the id. */
    private static boolean owns(String actionId) {
        return ACTIONS.stream().anyMatch(action -> action.id().equals(actionId));
    }

    private static String label(String actionId) {
        return ACTIONS.stream().filter(action -> action.id().equals(actionId))
            .findFirst().orElseThrow().label();
    }

    /**
     * Flips a switch, then draws the panel again in place of the message that asked.
     *
     * <p>A click on the panel therefore changes the button that it clicked. A refusal leaves
     * the panel as it is and answers in a message of its own.
     */
    private void flip(BotInteraction event, Function<String, Optional<MessageEmbed>> change) {
        event.deferReply(true).queue();
        String guildId = event.getGuild().getId();
        Optional<MessageEmbed> refusal = change.apply(guildId);
        if (refusal.isPresent()) {
            event.getHook().sendEphemeral(refusal.get());
            return;
        }
        event.getHook().editComponents(panel(status(guildId), true, guildCtx.isFoundryGm(event),
            WorldScope.categoryId(guildId))).queue();
    }

    // ------------------------------------------------------------------ view

    /** The world that the guild talks to, as the relay lists it. */
    record World(String title, boolean online) {}

    /**
     * What the status card shows.
     *
     * @param guild         the guild row
     * @param world         the current world, or null when the relay list failed or does not hold it
     * @param roundTripMs   the answer time of the relay, or null when it did not answer
     * @param linkedMembers the Discord members with a verified link in the current world
     */
    record Status(GuildConfig guild, World world, Long roundTripMs, int linkedMembers) {}

    /** Reads the status of a guild, or null when the guild has no relay row. */
    private Status status(String guildId) {
        Optional<GuildConfig> found = guildConfigRepo.findByGuildId(guildId);
        if (found.isEmpty()) return null;
        GuildConfig guild = found.get();
        World current = world(guild);
        if (servers.restricted() && current == null) guild.clientId = null;
        int linked = guild.clientId == null || guild.clientId.isBlank() ? 0 : userMappingRepo.findVerifiedInWorld(guildId, guild.clientId).size();
        return new Status(guild, current, roundTrip(guild), linked);
    }

    private World world(GuildConfig guild) {
        return SetupCommands.findClient(coreClient, guild)
            .map(client -> new World(servers.restricted() ? servers.label(client) : SetupCommands.worldName(client),
                client.path("isOnline").asBoolean(false)))
            .orElse(null);
    }

    private Long roundTrip(GuildConfig guild) {
        try {
            return relayClient.healthRoundTrip(guild.relayUrl);
        } catch (RuntimeException e) {
            log.debugf("Status: health read failed for guild %s: %s", guild.guildId, e.getMessage());
            return null;
        }
    }

    /**
     * The panel.
     *
     * <p>A Foundry GM with no Manage Server permission gets Manage players alone. A server admin
     * on a server with no relay row gets Connect to relay alone. A server admin on a paired
     * server gets the status and every control.
     *
     * @param status the status of the guild, or null when the guild has no relay row
     */
    static ComponentView panel(Status status, boolean admin, boolean gm) {
        return panel(status, admin, gm, null);
    }

    static ComponentView panel(Status status, boolean admin, boolean gm, String categoryId) {
        List<ContainerChildComponent> children = new ArrayList<>();
        children.add(TextDisplay.of(categoryId == null ? "### Server settings"
            : "### World settings for <#" + categoryId + ">"));
        if (!admin) {
            children.add(TextDisplay.of("Manage the players of this world."));
            children.add(ActionRow.of(Button.primary(PLAYERS, label(PLAYERS))));
        } else if (status == null) {
            children.add(TextDisplay.of(categoryId == null ? Texts.NOT_CONNECTED
                : "This category is not connected to a Foundry world yet."));
            children.add(ActionRow.of(Button.primary(CONNECT, label(CONNECT))));
        } else {
            GuildConfig guild = status.guild();
            children.add(TextDisplay.of(statusText(status)));
            children.add(Separator.createDivider(Separator.Spacing.SMALL));
            List<Button> setup = new ArrayList<>(List.of(
                Button.secondary(CONNECT, label(CONNECT)),
                Button.secondary(WORLD, label(WORLD)),
                Button.secondary(CHANNELS, label(CHANNELS))));
            if (gm) setup.add(Button.secondary(PLAYERS, label(PLAYERS)));
            children.add(ActionRow.of(setup));
            children.add(ActionRow.of(
                toggle(STREAMING, "Streaming", guild.sseEnabled),
                toggle(WHISPER_SYNC, "Whisper sync", guild.whisperSync),
                Button.secondary(HP_ALERT, label(HP_ALERT))));
            children.add(TextDisplay.of("-# Built for relay " + GeneratedCapabilities.SPEC_VERSION));
        }
        return ComponentView.of(Container.of(children).withAccentColor(EmbedFactory.COLOR_NORMAL));
    }

    /** A switch shows its state on the button, and a click flips it. */
    private static Button toggle(String id, String name, boolean on) {
        return on ? Button.success(id, name + ": on") : Button.secondary(id, name + ": off");
    }

    static String statusText(Status status) {
        GuildConfig guild = status.guild();
        StringBuilder text = new StringBuilder("Relay: `").append(guild.relayUrl).append("` · World: ");
        if (guild.clientId == null || guild.clientId.isBlank()) {
            text.append("none chosen");
        } else if (status.world() == null) {
            text.append('`').append(guild.clientId).append('`');
        } else {
            text.append("**").append(status.world().title()).append("** (`").append(guild.clientId).append("`)");
            if (!status.world().online()) text.append(", offline");
        }
        text.append("\nRelay round trip: ")
            .append(status.roundTripMs() == null ? "no answer" : status.roundTripMs() + " ms");
        text.append("\n\n**Channels**");
        for (ChannelKind kind : ChannelKind.values()) {
            String id = kind.channelId(guild);
            text.append('\n').append(kind.label).append(": ").append(id == null ? "Not set" : "<#" + id + ">");
        }
        text.append("\n\nStreaming: ").append(guild.sseEnabled ? "on" : "off")
            .append(" · Whisper sync: ").append(guild.whisperSync ? "on" : "off")
            .append(" · HP alert: ").append(guild.hpAlertPercent == 0 ? "off" : guild.hpAlertPercent + "%");
        text.append("\nLinked members: ").append(status.linkedMembers());
        return text.toString();
    }

    // -------------------------------------------------------------- controls

    public void handleSelect(BotSelectInteraction event) {
        String id = event.getComponentId();
        if (id.startsWith(CHANNEL)) {
            ChannelKind kind = ChannelKind.byKey(id.substring(CHANNEL.length()));
            String channelId = first(event);
            if (kind == null || !isSnowflake(channelId)) return;
            if (!guildCtx.requireServerAdmin(asCommand(event))) return;
            event.deferEdit();
            event.getHook().sendEphemeral(setup.setChannel(event.getGuild().getId(), kind, channelId));
            return;
        }
        if (id.equals("settings:player")) {
            if (!guildCtx.requireFoundryGm(asCommand(event))) return;
            event.deferEdit();
            showPlayerActions(event.getHook(), first(event));
            return;
        }
        if (id.startsWith(LINK_USER)) {
            // The read comes before the GM test, and the save refuses a row that changed since
            // this read. Thus a pairing that ends after the GM test stores no link.
            Optional<GuildConfig> asRead = event.getGuild() == null ? Optional.empty()
                : guildConfigRepo.findByGuildId(event.getGuild().getId());
            if (!guildCtx.requireFoundryGm(asCommand(event))) return;
            event.deferEdit();
            saveGmLink(event, asRead, id.substring(LINK_USER.length()), first(event));
        }
    }

    public void handleButton(BotButtonInteraction event) {
        String id = event.getComponentId();
        // A button of the panel, or the button that a control leaves behind when it could not
        // open its modal as the first answer. runLocal tests the level.
        if (owns(id)) {
            runLocal(SyntheticInteraction.from(event).ephemeral()
                .acknowledgeWith(event::deferEdit).modalsWith(event::openModal).build(), id);
            return;
        }
        String[] parts = id.split(":", 3);
        if (parts.length < 3) return;
        if (!guildCtx.requireFoundryGm(asCommand(event))) return;
        switch (parts[1]) {
            case "plink" -> {
                event.deferEdit();
                showFoundryUserPicker(event.getHook(), event.getGuild().getId(), parts[2]);
            }
            case "punlink" -> {
                event.deferEdit();
                unlink(event.getHook(), event.getGuild().getId(), parts[2]);
            }
            default -> { }
        }
    }

    public void handleModal(BotModalInteraction event) {
        String id = LocalModals.actionId(event.getModalId());
        if (!id.equals(CONNECT) && !id.equals(HP_ALERT)) return;
        if (!guildCtx.requireServerAdmin(asCommand(event))) return;
        LocalModals.acknowledge(event);
        BotHook hook = SyntheticInteraction.from(event).ephemeral().build().getHook();
        String guildId = event.getGuild().getId();
        if (id.equals(CONNECT)) {
            BotInteraction caller = asCommand(event);
            setup.connect(guildId, GuildContextService.discordUserId(caller), discordName(caller),
                event.getValue("url"), hook);
            return;
        }
        Integer percent = HitPointChange.wholeNumber(event.getValue("percent"));
        hook.sendMessageEmbeds(percent == null || percent < 0 || percent > 100
            ? EmbedFactory.error("HP alert not set", HP_ALERT_RANGE)
            : setup.setHpAlert(guildId, percent)).queue();
    }

    /** The Discord user name of the member who started the interaction, or null. */
    private static String discordName(BotInteraction event) {
        return event.getMember() == null || event.getMember().getUser() == null ? null
            : event.getMember().getUser().getName();
    }

    /**
     * The click, as an interaction that a command handler can answer.
     *
     * <p>A refusal writes through the hook, so it must acknowledge the component first. The
     * result therefore carries the {@code deferEdit} of the component, which it runs on the
     * first answer and never twice.
     */
    private static BotInteraction asCommand(BotSelectInteraction event) {
        return SyntheticInteraction.from(event).ephemeral()
            .acknowledgeWith(event::deferEdit).build();
    }

    private static BotInteraction asCommand(BotButtonInteraction event) {
        return SyntheticInteraction.from(event).ephemeral()
            .acknowledgeWith(event::deferEdit).build();
    }

    private static BotInteraction asCommand(BotModalInteraction event) {
        return SyntheticInteraction.from(event).ephemeral()
            .acknowledgeWith(event::deferEdit).build();
    }

    // --------------------------------------------------------------- screens

    private void showChannelPickers(BotHook hook) {
        List<ActionRow> rows = new ArrayList<>();
        for (ChannelKind kind : ChannelKind.values()) {
            rows.add(ActionRow.of(channelSelect(kind)));
        }
        hook.sendMessageEmbeds(
                EmbedFactory.base("Set channels", EmbedFactory.COLOR_NORMAL)
                    .setDescription("Choose a channel for each purpose.").build())
            .addComponents(rows.toArray(ActionRow[]::new))
            .setEphemeral(true)
            .queue();
    }

    /**
     * The select of one channel kind. It lists the text channels and the announcement
     * channels, as {@code SetupCommands.setChannel} accepts them. It lists no voice channel, no
     * category, no forum and no thread.
     */
    static EntitySelectMenu channelSelect(ChannelKind kind) {
        return EntitySelectMenu.create(CHANNEL + kind.key, SelectTarget.CHANNEL)
            .setChannelTypes(ChannelType.TEXT, ChannelType.NEWS)
            .setPlaceholder(kind.label).build();
    }

    private void showPlayerPicker(BotHook hook) {
        hook.sendMessageEmbeds(
                EmbedFactory.base("Manage players", EmbedFactory.COLOR_NORMAL)
                    .setDescription("Choose a Discord member to manage.").build())
            .addComponents(ActionRow.of(EntitySelectMenu.create("settings:player", SelectTarget.USER)
                .setPlaceholder("Choose a member…").build()))
            .setEphemeral(true)
            .queue();
    }

    private void showPlayerActions(BotHook hook, String uid) {
        if (uid == null || uid.isBlank()) return;
        hook.sendMessageEmbeds(
                EmbedFactory.base("Manage players", EmbedFactory.COLOR_NORMAL)
                    .setDescription("These buttons act on <@" + uid + ">.").build())
            .addComponents(ActionRow.of(
                Button.primary("settings:plink:" + uid, "Link"),
                Button.danger("settings:punlink:" + uid, "Unlink")))
            .setEphemeral(true)
            .queue();
    }

    /**
     * The second picker of a GM link: the Foundry users with the Player or Trusted Player
     * role. A select holds at most 25 rows. A member whose user is not in the list can still
     * link with the code.
     */
    private void showFoundryUserPicker(BotHook hook, String guildId, String discordUserId) {
        if (!isSnowflake(discordUserId)) return;
        Optional<GuildConfig> guild = currentWorld(hook, guildId);
        if (guild.isEmpty()) return;
        List<FoundryUser> players;
        try {
            players = verification.users(guild.get()).stream()
                .filter(u -> LinkVerificationService.isPlayerRole(u.role()))
                .sorted(Comparator.comparing(FoundryUser::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        } catch (RelayException e) {
            log.warnf("GM link: user list read failed for guild %s: %s", guildId, e.getMessage());
            hook.sendEphemeral(EmbedFactory.error("Foundry is not reachable",
                Texts.FOUNDRY_UNREACHABLE));
            return;
        }
        if (players.isEmpty()) {
            hook.sendEphemeral(EmbedFactory.error("No players",
                "The world has no Foundry user with the Player or Trusted Player role."));
            return;
        }
        String text = "Choose the Foundry user for <@" + discordUserId + ">. The list shows only "
            + "the Player and Trusted Player roles. A link to a GM user needs the code from `/link`.";
        if (players.size() > SelectMenu.OPTIONS_MAX_AMOUNT) {
            text += "\n\nThe list shows " + SelectMenu.OPTIONS_MAX_AMOUNT + " of " + players.size()
                + " users. For a user that is not in the list, the member must run `/link`.";
        }
        hook.sendMessageEmbeds(EmbedFactory.base("Link a player", EmbedFactory.COLOR_NORMAL)
                .setDescription(text).build())
            .addComponents(ActionRow.of(LinkCommand.userSelect(LINK_USER + discordUserId,
                "Choose a Foundry user…", players)))
            .setEphemeral(true)
            .queue();
    }

    /** Removes the link of a member in the current world. */
    private void unlink(BotHook hook, String guildId, String discordUserId) {
        if (!isSnowflake(discordUserId)) return;
        Optional<GuildConfig> guild = currentWorld(hook, guildId);
        if (guild.isEmpty()) return;
        boolean removed = guildCtx.unlink(guild.get(), discordUserId);
        hook.sendEphemeral(removed
                ? EmbedFactory.success("User unlinked", "<@" + discordUserId + "> is no longer linked.")
                : EmbedFactory.error("No link", "<@" + discordUserId + "> was not linked."));
    }

    /** @param asRead the guild row as it was before the GM test of the caller */
    private void saveGmLink(BotSelectInteraction event, Optional<GuildConfig> asRead, String discordUserId,
                            String foundryUserId) {
        if (!isSnowflake(discordUserId) || foundryUserId.isBlank()) return;
        BotHook hook = event.getHook();
        Optional<GuildConfig> guild = withWorld(hook, asRead);
        if (guild.isEmpty()) return;
        Outcome outcome = verification.gmLink(guild.get(), discordUserId, foundryUserId,
            GuildContextService.discordUserId(asCommand(event)));
        hook.sendEphemeral(outcome.result() == Result.LINKED
                ? EmbedFactory.success("Linked", outcome.message())
                : EmbedFactory.error("Link failed", outcome.message()));
    }

    /** The guild row, when it has a world. Otherwise the method answers and gives empty. */
    private Optional<GuildConfig> currentWorld(BotHook hook, String guildId) {
        return withWorld(hook, guildConfigRepo.findByGuildId(guildId));
    }

    /** The row, when it has a world. Otherwise the method answers and gives empty. */
    private Optional<GuildConfig> withWorld(BotHook hook, Optional<GuildConfig> row) {
        Optional<GuildConfig> guild = row.filter(g -> g.clientId != null && !g.clientId.isBlank());
        if (guild.isEmpty()) {
            hook.sendEphemeral(EmbedFactory.error("No world", Texts.NO_WORLD));
        }
        return guild;
    }

    private static boolean isSnowflake(String id) {
        return id != null && id.matches("\\d{1,20}");
    }

    private String first(BotSelectInteraction event) {
        return event.getValues().isEmpty() ? "" : event.getValues().get(0);
    }
}
