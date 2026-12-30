package io.github.threehats.portal.bot;

import io.github.threehats.portal.commands.DoCommand;
import io.github.threehats.portal.commands.LinkCommand;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.format.Emojis;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.exceptions.InvalidTokenException;
import net.dv8tion.jda.api.interactions.InteractionContextType;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.CommandData;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.utils.messages.MessageRequest;
import org.jboss.logging.Logger;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Owns the JDA connection to Discord. At start-up it connects, registers the slash commands,
 * opens the event streams of each guild that has them on and uploads the missing emojis. In
 * test mode it does not connect.
 */
@ApplicationScoped
public class DiscordBotService {

    private static final Logger log = Logger.getLogger(DiscordBotService.class);

    @Inject BotConfig config;
    @Inject SlashCommandRouter router;
    @Inject SseSubscriptionManager sseManager;
    @Inject MessageRelayService messageRelay;

    /** How many handlers may wait on the relay at once. */
    private static final int EVENT_POOL_SIZE = 16;

    private volatile JDA jda;
    private ExecutorService eventPool;

    /**
     * The threads that run the interaction handlers.
     *
     * <p>Discord gives an interaction three seconds to get its first answer, and a handler
     * spends that budget on relay calls. The pool is therefore wide for its work: the threads
     * wait on a socket, they do not compute.
     */
    private static ExecutorService interactionPool() {
        AtomicInteger count = new AtomicInteger();
        return Executors.newFixedThreadPool(EVENT_POOL_SIZE, runnable -> {
            Thread thread = new Thread(runnable, "jda-events-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * The gateway intents. The chat relay reads the messages of the chat channel and their
     * text. No code reads the member list: Discord sends the member with each interaction
     * and each message. Thus the bot does not ask for the Server Members intent.
     */
    static final Set<GatewayIntent> INTENTS = Collections.unmodifiableSet(
        EnumSet.of(GatewayIntent.GUILD_MESSAGES, GatewayIntent.MESSAGE_CONTENT));

    void onStart(@Observes StartupEvent ev) {
        if (config.discordOff()) {
            log.info("Test mode: JDA does not start.");
            return;
        }
        log.info("Starting the Discord bot.");
        boolean ready = false;
        try {
            // Relayed Foundry text can hold a user id, thus by default no mention pings.
            // A message that must ping names its verified links with Pings.onlyLinked.
            MessageRequest.setDefaultMentions(EnumSet.noneOf(Message.MentionType.class));
            // Every handler calls the relay, and a relay call can take seconds. The default
            // event pool of JDA is null, which runs a handler on the gateway thread that reads
            // the WebSocket. One slow call would then hold up every other server. The pool
            // below moves handlers off that thread.
            eventPool = interactionPool();
            jda = JDABuilder.createLight(config.discordToken(), INTENTS)
                .setEventPool(eventPool, true)
                .addEventListeners(new BotEventListener(router, messageRelay, sseManager))
                .build();
            jda.awaitReady();
            ready = true;
            registerCommands();
            log.infof("Discord bot ready as %s", jda.getSelfUser().getName());
            sseManager.resubscribeEnabled();
            syncEmojis();
        } catch (Exception e) {
            startFailed(e, ready);
        }
    }

    /**
     * Ends a start that failed. The process continues with no Discord connection.
     *
     * <p>A failure after the login leaves a gateway that still answers interactions, while
     * the streams and the health check see no JDA. Thus the connection closes here.
     *
     * @param ready true when the failure came after the login
     */
    void startFailed(Exception e, boolean ready) {
        log.warn(startFailureText(e, ready));
        JDA failed = jda;
        jda = null;
        if (ready) {
            // Some streams can be open already, and no stream can post with no JDA.
            sseManager.unsubscribeAll();
        }
        if (failed != null) {
            failed.shutdown();
        }
        // The thread that starts the application must still see that it has to stop.
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
    }

    /** The log line for a start that failed, with the step that the operator must do. */
    static String startFailureText(Exception e, boolean ready) {
        String text = "Discord bot failed to start (" + e.getMessage()
            + "). The bot runs without a Discord connection.";
        if (e instanceof InvalidTokenException) {
            return text + " Discord refused the bot token. Set DISCORD_BOT_TOKEN to the token from the Bot page"
                + " of the Discord Developer Portal.";
        }
        if (!ready) {
            return text + " If Discord closed the connection during the login, the cause can be the"
                + " MESSAGE_CONTENT intent. The bot uses it. Enable it as a Privileged Gateway Intent"
                + " in the Discord Developer Portal.";
        }
        return text;
    }

    /**
     * Reads and uploads the icon set. This can upload almost 200 emojis on the first run,
     * and Discord limits that rate. Thus it runs on its own thread and start-up continues.
     */
    private void syncEmojis() {
        JDA ready = jda;
        Thread worker = new Thread(() -> Emojis.sync(ready, config.emojiUpload()), "emoji-sync");
        worker.setDaemon(true);
        worker.start();
    }

    void onStop(@Observes ShutdownEvent ev) {
        if (jda != null) {
            sseManager.unsubscribeAll();
            jda.shutdown();
            log.info("Discord bot shut down.");
        }
        // JDA owns the pool and shuts it down with itself. A dev-mode reload builds no JDA,
        // thus the pool of a failed start is closed here.
        if (eventPool != null && jda == null) {
            eventPool.shutdownNow();
        }
        eventPool = null;
    }

    public JDA getJda() {
        return jda;
    }

    /**
     * Registers the commands one time as global commands, limited to servers. Discord gives
     * global commands to every server of the bot, also to a server that joins later. A guild
     * command list shows each command a second time beside the global list. Thus this
     * method clears the guild lists of the servers that the bot is in now.
     */
    private void registerCommands() {
        jda.updateCommands().addCommands(buildCommands())
            .queue(cmds -> log.infof("Registered %d global slash commands", cmds.size()));
        for (Guild guild : jda.getGuilds()) {
            guild.updateCommands().queue();
        }
    }

    /** The slash commands. Each one works only in a server, not in a direct message. */
    static List<CommandData> buildCommands() {
        return Stream.<CommandData>of(
            hub("sheet", "Your character: sections, rolls, rests and hit points"),
            hub("encounter", "The encounter: turns, damage, targets, initiative"),
            hub("party", "The party roster, rewards, prompts and roll requests"),
            hub("world", "Scenes, playlists, macros, journals, files and the world time"),
            hub("chat", "Send, whisper and read the Foundry chat"),
            hub("settings", "Server setup (admin) and player links (GM)"),
            // The formula is optional. /roll 2d6+3 rolls at once, and a bare /roll opens the
            // roll hub, where the registry holds the table draws and the other roll actions.
            hub("roll", "Roll dice, or open the roll panel")
                .addOption(OptionType.STRING, "formula", "Dice formula. Example: 2d6+3", false),
            Commands.slash("switch-world", "Choose an active Foundry world and see your characters"),
            Commands.slash("help", "What the bot does and how to start"),
            Commands.slash("link", "Link your Discord account to your Foundry user")
                .addOptions(new OptionData(OptionType.STRING, LinkCommand.USER_OPTION,
                    "Your Foundry user. Leave it out to see or remove your link", false)
                    .setAutoComplete(true)),
            // One command to any action. The option carries the autocomplete list, which
            // holds every capability the invoking user may run. See DoCommand.
            Commands.slash("do", "Run any Foundry action by name")
                .addOptions(action("Start typing an action, then choose one", true))
        ).map(command -> command.setContexts(InteractionContextType.GUILD)).toList();
    }

    /**
     * One hub command, with the searchable action option that every hub carries.
     *
     * <p>A bare hub command opens the panel. The option is the short way: the user types a
     * few letters, Discord shows the matching actions of that hub, and the chosen action
     * opens with no group screen in the way. See {@code HubNavigation.jump}.
     */
    private static SlashCommandData hub(String name, String description) {
        return Commands.slash(name, description)
            .addOptions(action("Jump straight to an action of this command", false));
    }

    /** The most characters that Discord takes for the action option. */
    static final int ACTION_MAX_LENGTH = 100;

    private static OptionData action(String description, boolean required) {
        // The value of a choice has at most 100 characters. Without the limit, Discord takes
        // 6000 typed characters, and that text goes into the answer card.
        return new OptionData(OptionType.STRING, DoCommand.OPTION, description, required)
            .setAutoComplete(true)
            .setMaxLength(ACTION_MAX_LENGTH);
    }

}
