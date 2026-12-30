package io.github.threehats.portal.commands;

import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryServers;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.relay.RelayUrlPolicy;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.KeyRequestPoller;
import io.github.threehats.portal.service.LinkVerificationService;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.Texts;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The relay setup of a guild, which the {@code /settings} hub calls: the connection to a
 * relay, the choice of a world, the channels, the HP alert, the live stream and the whisper
 * mirror. Each change that the streams read restarts them.
 *
 * <p>No method holds a database transaction during a relay call or while the streams open.
 * Each method reads the relay first, stores its change with
 * {@link GuildConfigRepository#inTransaction}, and opens the streams after the commit.
 */
@ApplicationScoped
public class SetupCommands {

    private static final Logger log = Logger.getLogger(SetupCommands.class);

    @Inject FoundryServers servers = FoundryServers.UNRESTRICTED;
    @Inject GuildContextService guildCtx;
    @Inject GuildConfigRepository guildConfigRepo;
    @Inject SseSubscriptionManager sseManager;
    @Inject DiscordBotService botService;
    @Inject FoundryRelayClient relayClient;
    @Inject FoundryCoreClient coreClient;
    @Inject KeyRequestPoller keyRequestPoller;
    @Inject BotConfig botConfig;
    @Inject RelayUrlPolicy relayUrlPolicy;
    @Inject LinkVerificationService verification;
    @Inject UserMappingRepository userMappingRepo;

    /**
     * Lists the online worlds of the relay as a select. With one world online, the method
     * chooses it at once.
     */
    public void chooseWorld(String guildId, String discordUserId, BotHook hook) {
        Optional<GuildConfig> guildOpt = guildConfigRepo.findByGuildId(guildId);
        if (guildOpt.isEmpty()) {
            hook.sendMessageEmbeds(EmbedFactory.error("No relay", Texts.NO_RELAY)).queue();
            return;
        }
        GuildConfig guild = guildOpt.get();
        try {
            JsonNode response = coreClient.getClients(guild);
            List<SelectOption> options = new ArrayList<>();

            if (response.isArray()) {
                for (JsonNode c : response) {
                    if (!c.path("isOnline").asBoolean(false)) continue;
                    String clientId = clientIdOf(c);
                    if (clientId == null || clientId.isBlank()) continue;

                    String label = servers.restricted() ? servers.label(c) : worldName(c);
                    if (label.length() > 100) label = label.substring(0, 100);

                    String systemTitle = c.path("systemTitle").asText(c.path("systemId").asText(""));
                    String desc = (systemTitle.isBlank() ? "" : systemTitle + " — ") + clientId;
                    if (desc.length() > 100) desc = desc.substring(0, 100);

                    boolean isActive = clientId.equals(guild.clientId);
                    options.add(SelectOption.of(label, clientId).withDescription(desc).withDefault(isActive));
                }
            }

            if (options.isEmpty()) {
                if (servers.restricted()) {
                    hook.sendMessageEmbeds(EmbedFactory.error("No allowed server online",
                        "Check BOT_FOUNDRY_SERVERS. Each selected server needs one online world "
                            + "matching its configured world ID, title or Custom Client Name.")).queue();
                    return;
                }
                hook.sendMessageEmbeds(EmbedFactory.error("No worlds online",
                    "No Foundry world is online. Open your world in Foundry with the "
                        + "REST API module active, then try again.")).queue();
                return;
            }

            if (options.size() == 1) {
                String selectedId = options.get(0).getValue();
                String selectedLabel = options.get(0).getLabel();
                GuildConfig stored = change(guildId, row -> servers.select(row, selectedId));
                if (stored == null) {
                    hook.sendMessageEmbeds(EmbedFactory.error("No relay", Texts.NO_RELAY)).queue();
                    return;
                }
                restartStreams(stored);
                hook.sendMessageEmbeds(EmbedFactory.success("World connected",
                    "The bot chose **" + selectedLabel + "** automatically.\n`" + selectedId + "`"))
                    .addComponents(pairRows(stored, discordUserId).toArray(ActionRow[]::new))
                    .queue();
                return;
            }

            StringSelectMenu menu = StringSelectMenu.create("world-select:" + guild.guildId)
                .setPlaceholder("Choose a Foundry world…")
                .addOptions(options)
                .setMaxValues(1)
                .build();

            EmbedBuilder eb = EmbedFactory.base("Choose a world", EmbedFactory.COLOR_NORMAL);
            eb.setDescription(servers.restricted()
                ? "Choose a Foundry server. Portal will follow its active world."
                : "Multiple Foundry worlds are connected to your relay. Choose the world for this server:");
            hook.sendMessageEmbeds(eb.build())
                .addComponents(ActionRow.of(menu))
                .queue();

        } catch (Exception e) {
            hook.sendMessageEmbeds(EmbedFactory.error("Worlds not readable",
                RelayText.reasonOr(e, "The bot could not reach the relay."))).queue();
        }
    }

    public void handleWorldSelect(BotSelectInteraction event) {
        if (event.getGuild() == null) return;
        String guildId = event.getGuild().getId();
        String selectedClientId = event.getValues().isEmpty() ? null : event.getValues().get(0);
        if (!guildCtx.requireServerAdmin(SyntheticInteraction.from(event).ephemeral()
                .acknowledgeWith(event::deferEdit).build())) return;
        event.deferEdit();

        if (selectedClientId == null || selectedClientId.isBlank()) {
            event.getHook().editOriginalEmbeds(EmbedFactory.error("No world chosen", "You did not choose a world.")).queue();
            return;
        }

        if (servers.restricted()) {
            GuildConfig current = guildConfigRepo.findByGuildId(guildId).orElse(null);
            List<String> online;
            try {
                online = current == null ? List.of() : onlineClientIds(coreClient, current);
            } catch (RelayException e) {
                online = List.of();
            }
            if (!online.contains(selectedClientId)) {
                event.getHook().editOriginalEmbeds(EmbedFactory.error("Server unavailable",
                    "Choose an allowed server with an active world in `/settings`.")).queue();
                return;
            }
        }
        GuildConfig guild = change(guildId, row -> servers.select(row, selectedClientId));
        if (guild == null) {
            event.getHook().editOriginalEmbeds(EmbedFactory.error("No relay", Texts.NO_RELAY)).queue();
            return;
        }
        restartStreams(guild);

        String name = findClient(coreClient, guild)
            .map(client -> servers.restricted() ? servers.label(client) : worldName(client))
            .orElse(selectedClientId);

        String discordUserId = event.getUser() == null ? null : event.getUser().getId();
        event.getHook().editOriginal(pairRows(guild, discordUserId), EmbedFactory.success("World connected",
            "Now connected to **" + name + "**\n`" + selectedClientId + "`")).queue();
    }

    /**
     * The rows of the "World connected" message: the {@link LinkCommand#pairButton} while the
     * pairing link is open for this member. A pairing with no world online binds to this world.
     */
    private List<ActionRow> pairRows(GuildConfig guild, String discordUserId) {
        verification.bindPairingWorld(guild);
        return discordUserId != null && verification.pairingLinkOpen(guild, discordUserId)
            ? List.of(ActionRow.of(LinkCommand.pairButton(guild.guildId))) : List.of();
    }

    /**
     * Asks the relay for a key and waits for the approval.
     *
     * @param discordName the Discord user name of the admin, for the approval page of the relay
     * @param input       the relay URL that the admin typed, or null for the default relay
     */
    public void connect(String guildId, String discordUserId, String discordName, String input, BotHook hook) {
        if (input == null) input = botConfig.defaultRelayUrl();
        RelayUrlPolicy.Result check = relayUrlPolicy.check(input);
        if (check.normalizedUrl().isEmpty()) {
            log.warnf("Refused relay URL %s for guild %s: %s", input, guildId, check.logReason());
            hook.sendMessageEmbeds(urlRefusal(check.kind())).queue();
            return;
        }
        String url = check.normalizedUrl().get();

        try {
            JsonNode response = relayClient.requestKey(url, Map.of(
                "appName", "Discord Foundry VTT Portal",
                "appDescription", appDescription(discordName, discordUserId, serverName(guildId), guildId),
                "scopes", KeyRequestPoller.REQUIRED_SCOPES
            ));

            String code = response.path("code").asText("");
            String approvalUrl = response.path("approvalUrl").asText();
            Instant now = Instant.now();
            Instant expires = pollEnd(response.path("expiresAt").asText(""), now);
            if (code.isBlank() || expires == null) {
                log.warnf("Relay %s gave a key request answer that the bot cannot use, for guild %s", url, guildId);
                hook.sendMessageEmbeds(EmbedFactory.error("Connection failed", "The bot cannot read the "
                    + "answer of `" + url + "` to the key request. Check that the address is the "
                    + "address of a Foundry REST API relay.")).queue();
                return;
            }

            keyRequestPoller.startPolling(guildId, url, code, discordUserId, hook, expires,
                botService.getJda());

            // A completed pairing deletes each link of the guild. The admin must know before the approval.
            boolean hasLinks = userMappingRepo.count("guildId", guildId) > 0;
            String warning = WorldScope.categoryId(guildId) == null ? Texts.APPROVAL_REMOVES_LINKS
                : "Approval removes all Foundry links in this category. Each member must link again here.";
            long minutes = Math.max(1, (Duration.between(now, expires).toSeconds() + 59) / 60);
            hook.sendMessageEmbeds(EmbedFactory.success("Relay connection requested",
                "Approve the request in the relay dashboard: **[Approve](" + approvalUrl + ")**. "
                    + "The bot sees the approval and finishes the setup here. "
                    + "The approval link expires in " + minutes + (minutes == 1 ? " minute" : " minutes")
                    + ". Only you see these messages."
                    + (hasLinks ? "\n\n" + warning : ""))).queue();

        } catch (RelayException e) {
            hook.sendMessageEmbeds(connectFailure(e, url, guildId)).queue();
        }
    }

    /**
     * The text that the approval page of the relay shows. The relay owner gives GM access in
     * Discord to one member of one server, thus the text names both.
     */
    static String appDescription(String memberName, String memberId, String serverName, String guildId) {
        String member = shortName(memberName, 32);
        String server = shortName(serverName, 100);
        String category = WorldScope.categoryId(guildId);
        return "Discord bot for a Foundry world. The Discord member "
            + (member.isEmpty() ? "" : "@" + member + " ") + "(id " + memberId + ") started this request in the "
            + "Discord server " + (server.isEmpty() ? "" : "\"" + server + "\" ")
            + "(id " + WorldScope.guildId(guildId) + ")"
            + (category == null ? "" : " in category " + category) + ". "
            + "This member gets GM access in Discord.";
    }

    /** One line of at most {@code max} characters, with no control character and no quote. */
    private static String shortName(String name, int max) {
        if (name == null) return "";
        String line = name.replaceAll("[\\p{Cntrl}\"]", " ").strip();
        return line.length() <= max ? line : line.substring(0, max).strip() + "…";
    }

    /** The name of the server as Discord has it, or null when the bot does not have the server. */
    private String serverName(String guildId) {
        try {
            JDA jda = botService.getJda();
            Guild server = jda == null ? null : jda.getGuildById(WorldScope.guildId(guildId));
            return server == null ? null : server.getName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The start of the answer of a relay to a key request with a scope that it does not know. */
    private static final String SCOPE_REFUSAL = "Invalid scope:";

    /** The end of the poll, or null when the relay gave a time that does not parse. */
    private static Instant pollEnd(String expiresAt, Instant now) {
        try {
            return KeyRequestPoller.pollEnd(expiresAt, now);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * A transport failure names the URL that the admin typed and the two causes the admin can
     * fix. A relay that refuses a scope of the request is older than 4.0.0, which added scopes.
     * Each other status failure is a fault the admin cannot read, thus it gets an error id for
     * the log.
     */
    private static MessageEmbed connectFailure(RelayException e, String url, String guildId) {
        if (e.getHttpStatus() == 0) {
            log.infof("Key request to relay %s failed for guild %s: %s", url, guildId, e.getMessage());
            return EmbedFactory.error("Connection failed", "The bot could not connect to `" + url
                + "`. Check the address, and check that the relay runs.");
        }
        String reason = RelayText.reason(e);
        if (e.getHttpStatus() == 400 && reason != null && reason.startsWith(SCOPE_REFUSAL)) {
            log.infof("Relay %s refused a scope of the key request for guild %s: %s", url, guildId, reason);
            String scope = reason.substring(SCOPE_REFUSAL.length()).replaceAll("[^\\w:, -]", "").strip();
            return EmbedFactory.error("Relay too old", "The relay at `" + url + "` does not know "
                + (scope.isEmpty() ? "a scope" : "the scope `" + scope + "`")
                + " that the bot needs, thus the relay is older than 4.0.0. Update the relay to 4.0.0 or "
                + "later, then use `/settings` → Connect to relay again.");
        }
        String errorId = RelayText.newErrorId();
        log.warnf(e, "Key request %s to relay %s failed for guild %s", errorId, url, guildId);
        return EmbedFactory.error("Connection failed",
            "The relay at `" + url + "` did not accept the key request. " + RelayText.forReader(e, errorId));
    }

    private static MessageEmbed urlRefusal(RelayUrlPolicy.Kind kind) {
        return switch (kind) {
            case NO_SCHEME_UNKNOWN_HOST -> EmbedFactory.error("Relay URL not complete",
                "Type the full address with `http://` or `https://`. Example: `https://relay.example.com`.");
            case PLAIN_HTTP_PUBLIC -> EmbedFactory.error("Relay URL needs https",
                "This address is on the public internet, so the bot needs `https://`. "
                    + "For a relay on your own network, `http://` works with no setting.");
            case HOST_NOT_FOUND -> EmbedFactory.error("Relay not found",
                "The bot cannot find this host. Check the spelling of the address.");
            case BLOCKED -> EmbedFactory.error("Relay URL not allowed", "The bot cannot use this relay URL.");
            case OK -> throw new IllegalStateException("urlRefusal needs a refused URL");
        };
    }

    /**
     * Stores the channel of one kind. The id comes back from the client, thus the method reads
     * the channel from the guild of the interaction, and refuses an id that is not a text
     * channel or an announcement channel of that guild, or where the bot cannot write.
     *
     * @return the answer to show
     */
    public MessageEmbed setChannel(String guildId, ChannelKind kind, String channelId) {
        Optional<MessageEmbed> refusal = channelRefusal(guildId, kind, channelId);
        if (refusal.isPresent()) return refusal.get();
        Optional<GuildConfig> guildOpt = guildConfigRepo.findByGuildId(guildId);
        if (guildOpt.isEmpty()) return EmbedFactory.error("No relay", Texts.NO_RELAY);
        String discovered = discoverClientId(guildOpt.get());
        GuildConfig guild = change(guildId, row -> {
            kind.store(row, channelId);
            if (discovered != null && !hasWorld(row)) servers.select(row, discovered);
            guildConfigRepo.changed(guildId);
        });
        if (guild == null) return EmbedFactory.error("No relay", Texts.NO_RELAY);
        restartStreams(guild);
        return EmbedFactory.success(kind.confirmationTitle(), kind.confirmation(channelId));
    }

    /**
     * Changes the row of a guild in a short transaction.
     *
     * @return the row after the commit, or null when the guild has no row
     */
    private GuildConfig change(String guildId, Consumer<GuildConfig> change) {
        return guildConfigRepo.inTransaction(() -> {
            GuildConfig row = guildConfigRepo.findByGuildId(guildId).orElse(null);
            if (row != null) change.accept(row);
            return row;
        });
    }

    private static boolean hasWorld(GuildConfig guild) {
        return guild.clientId != null && !guild.clientId.isBlank();
    }

    /**
     * Why the stream cannot write the posts of this kind to this channel, or empty. A channel
     * can remove a permission that the bot has in the server. In test mode the bot has no
     * Discord to ask.
     */
    private Optional<MessageEmbed> channelRefusal(String guildId, ChannelKind kind, String channelId) {
        JDA jda = botService.getJda();
        if (jda == null) return Optional.empty();
        Guild server = jda.getGuildById(WorldScope.guildId(guildId));
        // The type of a text channel and of an announcement channel, the two kinds that the
        // select of /settings offers.
        StandardGuildMessageChannel channel = server == null ? null
            : server.getChannelById(StandardGuildMessageChannel.class, channelId);
        if (channel == null) {
            return Optional.of(EmbedFactory.error("Channel not set", "Choose a text channel or an announcement channel of this server."));
        }
        if (!guildId.equals(WorldScope.key(WorldScope.guildId(guildId), channel))) {
            return Optional.of(EmbedFactory.error("Channel not set",
                "This channel belongs to another world. Run `/settings` in the target channel."));
        }
        if (!channel.canTalk()) {
            return Optional.of(EmbedFactory.error("Channel not set", "The bot cannot write in <#" + channelId
                + ">. Give the bot the View Channel and Send Messages permissions there, then choose the "
                + "channel again."));
        }
        // The scene post is a text with an image file. The post of each other kind is an embed.
        Permission needed = kind == ChannelKind.SCENE ? Permission.MESSAGE_ATTACH_FILES : Permission.MESSAGE_EMBED_LINKS;
        if (!server.getSelfMember().hasPermission(channel, needed)) {
            return Optional.of(EmbedFactory.error("Channel not set", "The bot does not have the "
                + needed.getName() + " permission in <#" + channelId + ">, and the " + kind.label
                + " channel needs it. Give the bot this permission there, then choose the channel again."));
        }
        return Optional.empty();
    }

    /**
     * Stores the hit point percent of the alert, from 0 to 100. Zero turns it off.
     *
     * @return the answer to show
     */
    public MessageEmbed setHpAlert(String guildId, int percent) {
        GuildConfig guild = change(guildId, row -> row.hpAlertPercent = percent);
        if (guild == null) return EmbedFactory.error("No relay", Texts.NO_RELAY);
        restartStreams(guild);
        String msg = percent == 0 ? "HP alert: off." : "HP alert: " + percent + "%.";
        return EmbedFactory.success("HP alert set", msg);
    }

    /**
     * Turns the live stream on or off.
     *
     * @return the refusal to show, or empty when the stream changed
     */
    public Optional<MessageEmbed> flipStreaming(String guildId) {
        Optional<GuildConfig> guildOpt = guildConfigRepo.findByGuildId(guildId);
        if (guildOpt.isEmpty()) return Optional.of(EmbedFactory.error("No relay", Texts.NO_RELAY));
        GuildConfig before = guildOpt.get();
        if (before.sseEnabled) {
            if (change(guildId, row -> row.sseEnabled = false) == null) {
                return Optional.of(EmbedFactory.error("No relay", Texts.NO_RELAY));
            }
            sseManager.unsubscribe(guildId);
            return Optional.empty();
        }
        if (!ChannelKind.anySet(before)) {
            return Optional.of(EmbedFactory.error("No channel set", "Set a channel for "
                + ChannelKind.names() + " first. Use `/settings` → Set channels."));
        }
        String discovered = discoverClientId(before);
        if (!hasWorld(before) && discovered == null) {
            return Optional.of(EmbedFactory.error("No world", Texts.NO_WORLD));
        }
        GuildConfig guild = change(guildId, row -> {
            if (discovered != null && !hasWorld(row)) servers.select(row, discovered);
            row.sseEnabled = hasWorld(row);
        });
        if (guild == null) return Optional.of(EmbedFactory.error("No relay", Texts.NO_RELAY));
        if (!guild.sseEnabled) return Optional.of(EmbedFactory.error("No world", Texts.NO_WORLD));
        restartStreams(guild);
        return Optional.empty();
    }

    /**
     * Turns the mirror of the Foundry whispers into Discord direct messages on or off.
     *
     * @return the refusal to show, or empty when the setting changed
     */
    public Optional<MessageEmbed> flipWhisperSync(String guildId) {
        GuildConfig guild = change(guildId, row -> row.whisperSync = !row.whisperSync);
        if (guild == null) return Optional.of(EmbedFactory.error("No relay", Texts.NO_RELAY));
        restartStreams(guild);
        return Optional.empty();
    }

    /** The {@code clientId} of one entry of {@code GET /clients}. */
    static String clientIdOf(JsonNode client) {
        return client.path("clientId").asText(null);
    }

    /** The relay entry of the current world of a guild, or empty when none is chosen or the list read fails. */
    public static Optional<JsonNode> findClient(FoundryCoreClient core, GuildConfig guild) {
        if (guild.clientId == null || guild.clientId.isBlank()) return Optional.empty();
        try {
            for (JsonNode client : core.getClients(guild)) {
                if (guild.clientId.equals(clientIdOf(client))) return Optional.of(client);
            }
        } catch (RuntimeException e) {
            log.debugf("World list read failed for guild %s: %s", guild.guildId, e.getMessage());
        }
        return Optional.empty();
    }

    /** The name of a world as the relay lists it: the custom name, else the world title. */
    static String worldName(JsonNode client) {
        String custom = client.path("customName").asText("");
        if (!custom.isBlank()) return custom;
        return client.path("worldTitle").asText(client.path("worldId").asText(clientIdOf(client)));
    }

    /**
     * The one world that is online at the relay, for a guild that has no world. Null when the
     * guild has a world, when no world or more than one world is online, or when the read fails.
     */
    private String discoverClientId(GuildConfig guild) {
        if (hasWorld(guild) || (servers.restricted() && guild.foundryServer != null)) return null;
        try {
            List<String> onlineIds = onlineClientIds(coreClient, guild);
            if (onlineIds.size() == 1) {
                log.infof("Discovered clientId %s automatically for guild %s", onlineIds.get(0), guild.guildId);
                return onlineIds.get(0);
            } else if (onlineIds.size() > 1) {
                log.infof("Multiple worlds are online for guild %s, thus the bot chose none. A server admin chooses one with `/settings` → Choose world", guild.guildId);
            }
        } catch (Exception e) {
            log.warnf("Could not discover the clientId automatically for guild %s: %s", guild.guildId, e.getMessage());
        }
        return null;
    }

    /**
     * The client id of each world that is online for the key of the guild.
     *
     * @throws RuntimeException when the relay read fails
     */
    public static List<String> onlineClientIds(FoundryCoreClient core, GuildConfig guild) {
        JsonNode response = core.getClients(guild);
        List<String> onlineIds = new ArrayList<>();
        if (response.isArray()) {
            for (JsonNode c : response) {
                if (c.path("isOnline").asBoolean(false)) {
                    String id = clientIdOf(c);
                    if (id != null && !id.isBlank()) onlineIds.add(id);
                }
            }
        }
        return onlineIds;
    }

    /** The open streams hold the config of the moment they opened, thus a config change opens them again. */
    private void restartStreams(GuildConfig guild) {
        if (!guild.sseEnabled) return;
        sseManager.unsubscribe(guild.guildId);
        sseManager.subscribe(guild);
        log.infof("Opened the streams again for guild %s", guild.guildId);
    }
}
