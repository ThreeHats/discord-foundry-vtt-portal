package io.github.threehats.portal.menu.feed;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryRelayClient;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The named option lists that a modal select shows.
 *
 * <p>A list holds fixed options, or options that the world owns. A fixed list, such as the
 * 5e skills, comes from {@code capabilities/choices.json} and never changes. A live list, such as
 * the status effects of the world, comes from the relay and goes into a short lived store,
 * because the relay accepts 300 requests each minute for one key.
 *
 * <p>Every method answers. An unknown name, a user with no verified link, a guild with no
 * relay, and a failed request all give an empty list. A menu that shows an empty select is
 * better than a menu that shows a stack trace. A user with no link makes no relay call, and
 * a failed request does not go into the store.
 */
@ApplicationScoped
public class ChoiceListSource {

    private static final Logger log = Logger.getLogger(ChoiceListSource.class);

    /** Classpath location of the fixed lists. */
    public static final String RESOURCE = "capabilities/choices.json";

    /** The name of the live list of status effect ids. */
    public static final String STATUSES = "effects.statuses";

    /** How long a live list stays readable. */
    public static final Duration TTL = Duration.ofMinutes(2);

    /** The number of options that one select menu holds. */
    public static final int MAX_OPTIONS = Modals.MAX_OPTIONS;

    /** The longest label and the longest value that a select option holds. */
    public static final int MAX_TEXT = 100;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Inject
    GuildConfigRepository guilds;

    @Inject
    FoundryRelayClient relay;

    private final FeedCache<List<Modals.Choice>> cache = new FeedCache<>(TTL);
    private Map<String, List<Modals.Choice>> fixed = Map.of();

    /** Builds a source for a test, which needs no container. */
    public static ChoiceListSource of(GuildConfigRepository guilds, FoundryRelayClient relay) {
        ChoiceListSource source = new ChoiceListSource();
        source.guilds = guilds;
        source.relay = relay;
        source.load();
        return source;
    }

    @PostConstruct
    void load() {
        fixed = readResource();
        log.infof("Choice lists loaded: %d fixed lists from %s", fixed.size(), RESOURCE);
    }

    /** The options of one named list, or an empty list when the name is not known. */
    public List<Modals.Choice> resolve(String name, MenuContext ctx) {
        return resolve(name, ctx, null);
    }

    /**
     * The options of one named list of a guild that the caller holds. The read uses no
     * database, thus a thread with no request context can call it.
     *
     * @param guild the relay settings of the guild, or null to read them from the database
     */
    public List<Modals.Choice> resolve(String name, MenuContext ctx, GuildConfig guild) {
        if (name == null || name.isBlank()) {
            return List.of();
        }
        String key = name.trim();
        List<Modals.Choice> found = fixed.get(key);
        if (found != null) {
            return found;
        }
        if (STATUSES.equalsIgnoreCase(key)) {
            return live(ctx, guild, key, "/effects/list", "effects", "id", "name");
        }
        log.debugf("No choice list is named %s", key);
        return List.of();
    }

    /** True when the relay holds the list, thus a read of it can wait for the relay. */
    public boolean fromRelay(String name) {
        return name != null && !fixed.containsKey(name.trim()) && STATUSES.equalsIgnoreCase(name.trim());
    }

    /** The names of every fixed list. A test and a log line read this. */
    public List<String> fixedNames() {
        return List.copyOf(fixed.keySet());
    }

    // ------------------------------------------------------------------- live

    /**
     * Reads one list from the relay, and holds it for {@link #TTL} under {@link FeedCache#key}.
     */
    private List<Modals.Choice> live(MenuContext ctx, GuildConfig held, String name, String path,
                                     String arrayKey, String valueField, String labelField) {
        if (ctx == null || ctx.guildId() == null || ctx.foundryUserId() == null) {
            return List.of();
        }
        Optional<GuildConfig> guild = held != null ? Optional.of(held) : guilds.findByGuildId(ctx.guildId());
        if (guild.isEmpty()) {
            log.debugf("Guild %s has no relay configuration, so list %s stays empty", ctx.guildId(), name);
            return List.of();
        }
        List<Modals.Choice> answer = cache.get(FeedCache.key(ctx, guild.get(), name),
                () -> fetch(ctx, guild.get(), name, path, arrayKey, valueField, labelField));
        return answer == null ? List.of() : answer;
    }

    private List<Modals.Choice> fetch(MenuContext ctx, GuildConfig guild, String name, String path,
                                      String arrayKey, String valueField, String labelField) {
        try {
            JsonNode response = relay.get(guild, path, RelayQuery.forUser(ctx.foundryUserId()));
            List<Modals.Choice> out = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            int cut = 0;
            for (JsonNode row : RelayJson.collection(response, arrayKey)) {
                String value = RelayJson.text(row, valueField, "_id", "uuid");
                String label = RelayJson.text(row, labelField, "label", "title");
                if (value == null || value.length() > MAX_TEXT) {
                    continue;
                }
                // Discord refuses a select that holds one value two times.
                if (!seen.add(value)) {
                    continue;
                }
                if (out.size() >= MAX_OPTIONS) {
                    cut++;
                    continue;
                }
                out.add(Modals.Choice.of(value, trim(label == null ? value : label)));
            }
            if (cut > 0) {
                log.warnf("Choice list %s holds %d options for guild %s. A select menu holds %d, so the list is cut.",
                        name, out.size() + cut, ctx.guildId(), MAX_OPTIONS);
            }
            return List.copyOf(out);
        } catch (RuntimeException e) {
            log.warnf("Choice list %s failed for guild %s: %s", name, ctx.guildId(), e.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------------ fixed

    private static Map<String, List<Modals.Choice>> readResource() {
        String json = read();
        if (json == null) {
            log.warnf("%s is not on the classpath, so every fixed choice list is empty", RESOURCE);
            return Map.of();
        }
        try {
            JsonNode root = MAPPER.readTree(json);
            JsonNode lists = root.get("lists");
            JsonNode source = lists != null && lists.isObject() ? lists : root;
            Map<String, List<Modals.Choice>> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : source.properties()) {
                if (!entry.getValue().isArray()) {
                    continue;
                }
                List<Modals.Choice> choices = parse(entry.getKey(), entry.getValue());
                if (!choices.isEmpty()) {
                    out.put(entry.getKey(), choices);
                }
            }
            return Map.copyOf(out);
        } catch (IOException | RuntimeException e) {
            log.errorf(e, "%s is not usable, so every fixed choice list is empty", RESOURCE);
            return Map.of();
        }
    }

    private static List<Modals.Choice> parse(String name, JsonNode array) {
        List<Modals.Choice> out = new ArrayList<>();
        for (JsonNode row : array) {
            String value = row.isValueNode() ? row.asText() : RelayJson.text(row, "value", "id");
            String label = row.isValueNode() ? row.asText() : RelayJson.text(row, "label", "name");
            if (value == null || value.isBlank()) {
                continue;
            }
            if (value.length() > MAX_TEXT) {
                log.warnf("Choice list %s drops the value \"%s\", which is longer than %d characters",
                        name, value, MAX_TEXT);
                continue;
            }
            out.add(Modals.Choice.of(value, trim(label == null ? value : label)));
        }
        if (out.size() > MAX_OPTIONS) {
            log.warnf("Choice list %s holds %d options. A select menu holds %d, so the list is cut."
                    + " Give the parameter a picker instead.", name, out.size(), MAX_OPTIONS);
            return List.copyOf(out.subList(0, MAX_OPTIONS));
        }
        return List.copyOf(out);
    }

    private static String trim(String text) {
        String safe = text == null || text.isBlank() ? "?" : text.trim();
        return safe.length() <= MAX_TEXT ? safe : safe.substring(0, MAX_TEXT - 1) + "…";
    }

    private static String read() {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = ChoiceListSource.class.getClassLoader();
        }
        try (InputStream in = loader.getResourceAsStream(RESOURCE)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.errorf(e, "Failed to read %s from the classpath", RESOURCE);
            return null;
        }
    }
}
