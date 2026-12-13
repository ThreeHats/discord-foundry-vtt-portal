package io.github.threehats.portal.menu.feed;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.PickerItem;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActiveActorService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The lists that a picker pages and searches.
 *
 * <p>A feed gives the whole list, not one page. {@code Picker} pages it and searches it on
 * the bot, so a search reads every row. A real character holds 113 items, and a select menu
 * holds 25, which is why the list must arrive complete.
 *
 * <p>Each list goes into a short lived store, keyed by {@link FeedCache#key}. The relay
 * accepts 300 requests each minute for one key, and one user who pages a list would
 * otherwise send one request for each click. A failed read does not go into the store.
 *
 * <p>Every read carries the Foundry user id of the person who opened the menu. See
 * {@link RelayQuery} for why that claim is a correctness rule and not a preference.
 *
 * <p>Every method answers. A user with no verified link, a guild with no relay, an unknown
 * feed name and a failed request all give an empty list. A user with no link makes no relay
 * call.
 */
@ApplicationScoped
public class RelayPickerFeeds {

    private static final Logger log = Logger.getLogger(RelayPickerFeeds.class);

    /** How long one list stays readable. */
    public static final Duration TTL = Duration.ofSeconds(60);

    /** Every scene of the world. */
    public static final String SCENES = "world.scenes";

    /** The detail line of the active scene in the {@link #SCENES} feed. */
    public static final String ACTIVE_SCENE = "Active scene";

    /** Every macro the user may run. */
    public static final String MACROS = "world.macros";

    /** Every playlist of the world. */
    public static final String PLAYLISTS = "world.playlists";

    /** Every rollable table the user may read. */
    public static final String TABLES = "world.tables";

    /** Every actor the user may observe. */
    public static final String ACTORS = "world.actors";

    /**
     * Every actor the user may observe, the player characters first.
     *
     * <p>In a world with many NPCs, the characters can be far down {@link #ACTORS}, thus a
     * form that asks the party reads this list instead.
     */
    public static final String CHARACTERS = "world.characters";

    /**
     * Every Foundry user of the world, keyed by user id, the players first.
     *
     * <p>A form that asks the players thus gets them before the GM users.
     */
    public static final String PLAYERS = "world.players";

    /** Every journal entry the user may read. */
    public static final String JOURNALS = "world.journals";

    /** Every compendium pack the user may read. */
    public static final String COMPENDIUMS = "world.compendiums";

    /**
     * Every document of the world that the search index holds, keyed by uuid.
     *
     * <p>Some capabilities ask for a bare "document UUID". No user types one, so the feed
     * gives the list instead. The search index holds at most 500 rows, and the picker has a
     * "Type it instead" control for a document that the list does not hold.
     */
    public static final String DOCUMENTS = "world.documents";

    /** Every token of the active scene, keyed by name, because the relay matches by name. */
    public static final String SCENE_TOKEN_NAMES = "scene.tokenNames";

    /** Every token of the active scene that the user can see, keyed by token uuid. */
    public static final String SCENE_TOKENS = "scene.tokens";

    /**
     * The conditions of the world, keyed by status id. A world can hold more than the 25
     * options of a select, so the paged picker shows them.
     */
    public static final String STATUSES = "world.statuses";

    /** Every audio track of every playlist, keyed by file path. */
    public static final String SOUNDS = "world.sounds";

    /** The carried items of the active actor. */
    public static final String ACTOR_ITEMS = "actor.items";

    /** The spells of the active actor. */
    public static final String ACTOR_SPELLS = "actor.spells";

    /** The features, classes and background of the active actor. */
    public static final String ACTOR_FEATURES = "actor.features";

    /** The active effects of the active actor, keyed by the embedded effect id. */
    public static final String ACTOR_EFFECTS = "actor.effects";

    /**
     * Every item, spell and feature of the active actor, keyed by uuid.
     *
     * <p>The relay counts a feat as a feature and not as an item, so a picker over
     * {@link #ACTOR_ITEMS} alone can never reach one. A capability that acts on any owned
     * document, such as the charge writer, therefore reads this list instead.
     */
    public static final String ACTOR_ABILITIES = "actor.abilities";

    /** The spells of the active actor, keyed by name. */
    public static final String ACTOR_SPELL_NAMES = "actor.spellNames";

    /**
     * The document types that the "any document" feed lists, in reading order.
     *
     * <p>The relay refuses a search with no query and no filter, so the feed asks for one
     * type at a time. Six calls fill the list, and the store holds the answer for
     * {@link #TTL}. The relay accepts 300 requests a minute, so the cost is small.
     */
    private static final List<String> DOCUMENT_TYPES =
            List.of("Actor", "Item", "JournalEntry", "Scene", "RollTable", "Macro");

    /** How many rows of one document type the "any document" feed holds. */
    private static final int DOCUMENT_TYPE_LIMIT = 150;

    /** The 5e item types that count as a feature and not as carried gear. */
    private static final Set<String> FEATURE_TYPES = Set.of("feat", "class", "subclass", "background");

    /** The actor type of a player character in dnd5e, pf2e and most other systems. */
    private static final String CHARACTER_TYPE = "character";

    /** The 5e item type of a spell. */
    private static final String SPELL_TYPE = "spell";

    @Inject
    GuildConfigRepository guilds;

    @Inject
    FoundryRelayClient relay;

    @Inject
    ActiveActorService activeActors;

    private final FeedCache<List<PickerItem>> cache = new FeedCache<>(TTL);

    /** Builds a feed set for a test, which needs no container. */
    public static RelayPickerFeeds of(GuildConfigRepository guilds, FoundryRelayClient relay,
                                      ActiveActorService activeActors) {
        RelayPickerFeeds feeds = new RelayPickerFeeds();
        feeds.guilds = guilds;
        feeds.relay = relay;
        feeds.activeActors = activeActors;
        return feeds;
    }

    /** Every row of one feed, in the same order on each call, because the user reads a page number. */
    public List<PickerItem> items(String source, MenuContext ctx) {
        if (source == null || source.isBlank() || ctx == null || ctx.guildId() == null
                || ctx.foundryUserId() == null) {
            return List.of();
        }
        String name = source.trim();
        Optional<GuildConfig> guild = guilds.findByGuildId(ctx.guildId());
        if (guild.isEmpty()) {
            log.debugf("Guild %s has no relay configuration, so feed %s stays empty", ctx.guildId(), name);
            return List.of();
        }
        return items(name, ctx, guild.get());
    }

    /**
     * Every row of one feed of a guild that the caller holds. The read uses no database, thus
     * a thread with no request context can call it.
     */
    public List<PickerItem> items(String source, MenuContext ctx, GuildConfig guild) {
        if (source == null || source.isBlank() || ctx == null || ctx.foundryUserId() == null || guild == null) {
            return List.of();
        }
        String name = source.trim();
        List<PickerItem> answer = cache.get(FeedCache.key(ctx, guild, name), () -> load(name, ctx, guild));
        return answer == null ? List.of() : answer;
    }

    /**
     * The feed name as this class spells it.
     *
     * <p>A caller can write the name in any case. The match is against the list itself, not
     * against a lowercased constant, so a name of two words such as {@code actor.spellNames}
     * matches too.
     */
    private static String canonical(String name) {
        for (String known : names()) {
            if (known.equalsIgnoreCase(name)) {
                return known;
            }
        }
        return name;
    }

    /** The names of every feed this class serves. */
    public static List<String> names() {
        return List.of(SCENES, MACROS, PLAYLISTS, TABLES, ACTORS, CHARACTERS, PLAYERS,
                JOURNALS, COMPENDIUMS, DOCUMENTS,
                SCENE_TOKEN_NAMES, SCENE_TOKENS, SOUNDS, STATUSES,
                ACTOR_ITEMS, ACTOR_SPELLS, ACTOR_FEATURES, ACTOR_EFFECTS,
                ACTOR_ABILITIES, ACTOR_SPELL_NAMES);
    }

    // ------------------------------------------------------------------ feeds

    private List<PickerItem> load(String name, MenuContext ctx, GuildConfig guild) {
        try {
            return switch (canonical(name)) {
                case SCENES -> scenes(ctx, guild);
                case MACROS -> macros(ctx, guild);
                case PLAYLISTS -> playlists(ctx, guild);
                case TABLES -> tables(ctx, guild);
                case ACTORS -> worldActors(ctx, guild, false);
                case CHARACTERS -> worldActors(ctx, guild, true);
                case PLAYERS -> players(ctx, guild);
                case JOURNALS -> journals(ctx, guild);
                case COMPENDIUMS -> compendiums(ctx, guild);
                case DOCUMENTS -> documents(ctx, guild);
                case SCENE_TOKEN_NAMES -> sceneTokenNames(ctx, guild);
                case SCENE_TOKENS -> sceneTokens(ctx, guild);
                case SOUNDS -> sounds(ctx, guild);
                case STATUSES -> statuses(ctx, guild);
                case ACTOR_ITEMS -> actorItems(ctx, guild, "items",
                        row -> !SPELL_TYPE.equals(type(row)) && !FEATURE_TYPES.contains(type(row)), false);
                case ACTOR_SPELLS -> actorItems(ctx, guild, "spells",
                        row -> SPELL_TYPE.equals(type(row)), false);
                case ACTOR_FEATURES -> actorItems(ctx, guild, "features",
                        row -> FEATURE_TYPES.contains(type(row)), false);
                case ACTOR_EFFECTS -> actorEffects(ctx, guild);
                case ACTOR_ABILITIES -> actorAbilities(ctx, guild);
                case ACTOR_SPELL_NAMES -> actorItems(ctx, guild, "spells",
                        row -> SPELL_TYPE.equals(type(row)), true);
                default -> {
                    log.debugf("No picker feed is named %s", name);
                    yield List.of();
                }
            };
        } catch (RuntimeException e) {
            log.warnf("Picker feed %s failed for guild %s: %s", name, ctx.guildId(), e.getMessage());
            return null;
        }
    }

    private List<PickerItem> scenes(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/scene",
                RelayQuery.forUser(ctx.foundryUserId(), "all", "true"));
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "scenes")) {
            add(out, id(row, "_id", "id", "uuid"), RelayJson.text(row, "name", "navName"),
                    row.path("active").asBoolean(false) ? ACTIVE_SCENE : RelayJson.text(row, "navName"));
        }
        return List.copyOf(out);
    }

    private List<PickerItem> macros(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/macros", RelayQuery.forUser(ctx.foundryUserId()));
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "macros")) {
            add(out, id(row, "uuid", "_id", "id"), RelayJson.text(row, "name"),
                    detail(RelayJson.text(row, "type"), RelayJson.text(row, "author")));
        }
        return List.copyOf(out);
    }

    private List<PickerItem> playlists(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/playlists", RelayQuery.forUser(ctx.foundryUserId()));
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "playlists")) {
            String tracks = row.path("sounds").isArray() ? row.path("sounds").size() + " tracks" : null;
            add(out, id(row, "id", "_id", "uuid"), RelayJson.text(row, "name"),
                    detail(row.path("playing").asBoolean(false) ? "Playing now" : null, tracks));
        }
        return List.copyOf(out);
    }

    private List<PickerItem> tables(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/tables", RelayQuery.forUser(ctx.foundryUserId()));
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "tables")) {
            String results = row.has("resultsCount") ? row.path("resultsCount").asInt() + " results" : null;
            add(out, id(row, "id", "_id", "uuid"), RelayJson.text(row, "name"),
                    detail(RelayJson.text(row, "formula"), results));
        }
        return List.copyOf(out);
    }

    /**
     * Every Foundry user, keyed by id. The users below the Assistant GM role come first, and
     * the GM users follow. Each part keeps the world order.
     */
    private List<PickerItem> players(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/users", RelayQuery.forUser(ctx.foundryUserId()));
        List<PickerItem> players = new ArrayList<>();
        List<PickerItem> gms = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "users")) {
            int role = row.path("role").asInt(0);
            add(role >= CallerLink.ASSISTANT_GM ? gms : players, id(row, "id", "_id"), RelayJson.text(row, "name"),
                    CallerLink.roleName(role));
        }
        players.addAll(gms);
        return List.copyOf(players);
    }

    /**
     * Every actor of the world, keyed by uuid.
     *
     * <p>The uuid comes first because every capability that takes an actor asks for one:
     * {@code /spawn-token} wants {@code actorUuid}, and {@code /actors/{actorId}/hp}
     * documents its path value as "UUID of the actor (or a token uuid)". A bare document id
     * does not resolve through {@code fromUuid}.
     *
     * <p>With {@code charactersFirst}, the actors of type {@code character} come first, and
     * the other actors follow. Each part keeps the world order.
     */
    private List<PickerItem> worldActors(MenuContext ctx, GuildConfig guild, boolean charactersFirst) {
        List<PickerItem> characters = new ArrayList<>();
        if (charactersFirst) {
            // A world can hold more actors than one answer. The characters come in their own
            // call, so that a long list of NPCs cannot push them out.
            for (JsonNode row : RelayJson.collection(actorSummary(ctx, guild, CHARACTER_TYPE), "actors")) {
                add(characters, id(row, "uuid", "id", "_id"), RelayJson.text(row, "name"),
                        detail(RelayJson.text(row, "type"), hp(row)));
            }
        }
        List<PickerItem> others = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(actorSummary(ctx, guild, null), "actors")) {
            String type = RelayJson.text(row, "type");
            if (charactersFirst && CHARACTER_TYPE.equals(type)) continue;
            add(others, id(row, "uuid", "id", "_id"), RelayJson.text(row, "name"), detail(type, hp(row)));
        }
        characters.addAll(others);
        return List.copyOf(characters);
    }

    /** The largest actor list that the module gives in one answer. Its default is 200. */
    public static final int ACTOR_LIMIT = 1000;

    private JsonNode actorSummary(MenuContext ctx, GuildConfig guild, String actorType) {
        Map<String, String> query = RelayQuery.forUser(ctx.foundryUserId());
        query.put("limit", String.valueOf(ACTOR_LIMIT));
        if (actorType != null) query.put("actorType", actorType);
        return relay.get(guild, "/actors/summary", query);
    }

    /**
     * Every journal entry of the world.
     *
     * <p>The relay has no list route for journals, so the feed asks the search index for the
     * document type. {@code minified} keeps the answer to the uuid, the id and the name,
     * which is all a picker row holds.
     */
    private List<PickerItem> journals(MenuContext ctx, GuildConfig guild) {
        Map<String, String> query = RelayQuery.forUser(ctx.foundryUserId(), "filter", "JournalEntry");
        query.put("minified", "true");
        query.put("excludeCompendiums", "true");
        query.put("limit", "500");
        JsonNode answer = relay.get(guild, "/search", query);
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "results")) {
            add(out, id(row, "uuid", "_id", "id"), RelayJson.text(row, "name"), null);
        }
        return List.copyOf(out);
    }

    /** Every compendium pack, keyed by its collection id, such as {@code dnd5e.monsters}. */
    private List<PickerItem> compendiums(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/compendium", RelayQuery.forUser(ctx.foundryUserId()));
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "compendiums", "packs")) {
            String size = row.has("size") && row.path("size").isNumber()
                    ? row.path("size").asInt() + " entries" : null;
            add(out, id(row, "id", "collection"), RelayJson.text(row, "label", "name"),
                    detail(RelayJson.text(row, "documentType"), size));
        }
        return List.copyOf(out);
    }

    /**
     * Every document that the search index of the world holds, keyed by uuid.
     *
     * <p>The read is the one that the journal feed makes, with no type filter. No reader
     * types a bare document uuid, so the list is the answer even when it holds many rows.
     * The detail line names the document type, thus a search for "goblin" separates the
     * actor from the journal entry. When every search fails, the answer is null, thus the
     * store keeps nothing.
     */
    private List<PickerItem> documents(MenuContext ctx, GuildConfig guild) {
        List<PickerItem> out = new ArrayList<>();
        boolean answered = false;
        for (String type : DOCUMENT_TYPES) {
            List<PickerItem> found = search(ctx, guild, type, DOCUMENT_TYPE_LIMIT);
            if (found != null) {
                out.addAll(found);
                answered = true;
            }
        }
        if (!answered) {
            return null;
        }
        List<PickerItem> merged = new ArrayList<>(out.size());
        for (PickerItem item : out) {
            add(merged, item.id(), item.label(), item.detail());
        }
        return List.copyOf(merged);
    }

    /**
     * One document type out of the search index, keyed by uuid.
     *
     * <p>The relay refuses a search that carries neither a query nor a filter, so a feed
     * that wants the whole world asks for one type at a time. The answers go into one list,
     * and the store holds that list for {@link #TTL}, so the calls happen one time a minute
     * at most. A failed search gives null.
     */
    private List<PickerItem> search(MenuContext ctx, GuildConfig guild, String documentType,
                                    int limit) {
        Map<String, String> query = RelayQuery.forUser(ctx.foundryUserId(), "filter", documentType);
        query.put("minified", "true");
        query.put("excludeCompendiums", "true");
        query.put("limit", String.valueOf(limit));
        List<PickerItem> out = new ArrayList<>();
        try {
            for (JsonNode row : RelayJson.collection(relay.get(guild, "/search", query), "results")) {
                add(out, id(row, "uuid"), RelayJson.text(row, "name"),
                        RelayJson.text(row, "documentType") == null
                                ? documentType : RelayJson.text(row, "documentType"));
            }
        } catch (RuntimeException e) {
            log.debugf("Search for %s failed in guild %s: %s", documentType, ctx.guildId(),
                    e.getMessage());
            return null;
        }
        return out;
    }

    /**
     * The token names of the active scene.
     *
     * <p>The relay matches a token by name, not by id, on move-token and select-tokens. The
     * row value is therefore the name. Two tokens of one scene often carry the same name,
     * and a select menu refuses a repeated value, so {@link #add} keeps the first row of
     * each name. That matches what the relay does with the name as well.
     */
    private List<PickerItem> sceneTokenNames(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/canvas/tokens", RelayQuery.forUser(ctx.foundryUserId()));
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "data", "tokens", "documents")) {
            String name = RelayJson.text(row, "name");
            add(out, name, name, row.path("hidden").asBoolean(false) ? "Hidden token" : null);
        }
        return List.copyOf(out);
    }

    /**
     * The tokens of the active scene, keyed by uuid.
     *
     * <p>The read carries the user id, thus the relay leaves out a token that the user cannot
     * see. A hidden token is left out for a player as well. The module sends a token without
     * its uuid, so the feed builds it from the scene id of the answer and the token id.
     */
    private List<PickerItem> sceneTokens(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/canvas/tokens", RelayQuery.forUser(ctx.foundryUserId()));
        String sceneId = RelayJson.text(answer, "sceneId");
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "data", "tokens", "documents")) {
            boolean hidden = row.path("hidden").asBoolean(false);
            if (hidden && !ctx.gm()) {
                continue;
            }
            add(out, tokenUuid(sceneId, row), RelayJson.text(row, "name"), hidden ? "Hidden token" : null);
        }
        return List.copyOf(out);
    }

    /** The uuid of one token of a scene, or null when the row or the scene id is missing. */
    private static String tokenUuid(String sceneId, JsonNode row) {
        String uuid = RelayJson.text(row, "uuid");
        if (uuid != null) {
            return uuid;
        }
        String tokenId = RelayJson.text(row, "_id", "id");
        return tokenId == null || sceneId == null ? null : "Scene." + sceneId + ".Token." + tokenId;
    }

    /** Every audio track of every playlist, keyed by the file path that the relay plays. */
    private List<PickerItem> sounds(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/playlists", RelayQuery.forUser(ctx.foundryUserId()));
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode playlist : RelayJson.collection(answer, "playlists")) {
            String album = RelayJson.text(playlist, "name");
            for (JsonNode sound : playlist.path("sounds")) {
                add(out, id(sound, "path", "src"), RelayJson.text(sound, "name"), album);
            }
        }
        return List.copyOf(out);
    }

    /**
     * Every item, spell and feature of the active actor.
     *
     * <p>The relay splits the sheet into three parts, and a picker over one part alone
     * cannot reach the other two. The charge writer takes a uuid and accepts all three. The
     * detail line names the 5e item type, thus a reader tells a spell from a feature that
     * carries the same name.
     */
    private List<PickerItem> actorAbilities(MenuContext ctx, GuildConfig guild) {
        List<PickerItem> out = new ArrayList<>();
        for (String detail : new String[] {"items", "spells", "features"}) {
            List<PickerItem> part = actorItems(ctx, guild, detail, row -> true, false);
            if (part == null) {
                return null;
            }
            out.addAll(part);
        }
        List<PickerItem> merged = new ArrayList<>();
        for (PickerItem item : out) {
            add(merged, item.id(), item.label(), item.detail());
        }
        return List.copyOf(merged);
    }

    /**
     * The active effects of the active actor, keyed by the embedded effect id.
     *
     * <p>The module deletes an effect with {@code actor.effects.get(effectId)}, so the row
     * value is that id and not the uuid. A condition carries a status id as well, and the
     * overlay gives the conditions their own list, thus the detail line names the status.
     * An effect that no status supplies, such as one a spell applied, is reachable only
     * through this list.
     */
    /** The status effects of the world, in the order of the world. */
    private List<PickerItem> statuses(MenuContext ctx, GuildConfig guild) {
        JsonNode answer = relay.get(guild, "/effects/list", RelayQuery.forUser(ctx.foundryUserId()));
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "effects")) {
            add(out, id(row, "id"), RelayJson.text(row, "name", "label"), null);
        }
        return List.copyOf(out);
    }

    private List<PickerItem> actorEffects(MenuContext ctx, GuildConfig guild) {
        String actorUuid = activeActor(ctx, guild);
        if (actorUuid == null) {
            log.debugf("Discord user %s has no active actor, so feed %s stays empty",
                    ctx.discordUserId(), ACTOR_EFFECTS);
            return null;
        }
        JsonNode answer = relay.get(guild, "/effects",
                RelayQuery.forUser(ctx.foundryUserId(), "uuid", actorUuid));
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, "effects")) {
            add(out, id(row, "id", "_id"), RelayJson.text(row, "name", "label"),
                    detail(row.path("disabled").asBoolean(false) ? "Disabled" : null, statuses(row)));
        }
        return List.copyOf(out);
    }

    /**
     * Reads one part of the sheet of the active actor.
     *
     * <p>The relay splits the sheet itself, so the answer holds a {@code spells} key, an
     * {@code items} key and a {@code features} key. The filter runs a second time here,
     * because an answer that holds one combined list must still give the correct part.
     */
    private List<PickerItem> actorItems(MenuContext ctx, GuildConfig guild, String detail,
                                        Predicate<JsonNode> keep, boolean byName) {
        String actorUuid = activeActor(ctx, guild);
        if (actorUuid == null) {
            log.debugf("Discord user %s has no active actor, so feed actor.%s stays empty",
                    ctx.discordUserId(), detail);
            return null;
        }
        Map<String, String> query = RelayQuery.forUser(ctx.foundryUserId(), "actorUuid", actorUuid);
        query.put("details", "[\"" + detail + "\"]");
        JsonNode answer = relay.get(guild, "/dnd5e/get-actor-details", query);
        List<PickerItem> out = new ArrayList<>();
        for (JsonNode row : RelayJson.collection(answer, detail, "items")) {
            if (!keep.test(row)) {
                continue;
            }
            String name = RelayJson.text(row, "name");
            // A "…Name" capability sends the name on the wire, and the uuid capabilities
            // send the uuid. One read therefore serves both, with a different row value.
            add(out, byName ? name : itemUuid(actorUuid, row), name, type(row));
        }
        return List.copyOf(out);
    }

    /** The actor that the invoking user acts as, or null when the user has none. */
    private String activeActor(MenuContext ctx, GuildConfig guild) {
        try {
            return activeActors.uuid(guild, ctx.discordUserId());
        } catch (RelayException e) {
            log.warnf("Could not resolve the active actor of %s: %s", ctx.discordUserId(), e.getMessage());
            return null;
        }
    }

    // ---------------------------------------------------------------- reading

    /**
     * Adds one row, and drops a row that cannot travel in a select option.
     *
     * <p>A repeated value goes as well. Discord refuses a select menu that holds one value
     * twice, and a feed keyed by name meets that case often: eight goblins of one encounter
     * carry one name, and the relay acts on the name, so one row says the same thing.
     */
    private static void add(List<PickerItem> out, String id, String label, String detail) {
        if (id == null || id.isBlank()) {
            return;
        }
        if (id.length() > PickerItem.MAX_VALUE_LENGTH) {
            log.debugf("A picker row carries the id \"%s\", which is longer than %d characters",
                    id, PickerItem.MAX_VALUE_LENGTH);
            return;
        }
        for (PickerItem seen : out) {
            if (seen.id().equals(id)) {
                return;
            }
        }
        out.add(PickerItem.of(id, label == null || label.isBlank() ? id : label, detail));
    }

    /** The status ids of one active effect, or null when the effect carries none. */
    private static String statuses(JsonNode row) {
        JsonNode list = row.path("statuses");
        if (!list.isArray() || list.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode status : list) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(status.asText());
        }
        return sb.toString();
    }

    private static String id(JsonNode row, String... fields) {
        return RelayJson.text(row, fields);
    }

    /**
     * The full uuid of one item of an actor.
     *
     * <p>The Foundry module sends an embedded item without a {@code uuid} field, because
     * {@code toObject} drops it. The uuid is what a capability parameter needs, so the feed
     * builds it from the actor uuid and the item id.
     */
    private static String itemUuid(String actorUuid, JsonNode row) {
        String uuid = RelayJson.text(row, "uuid");
        if (uuid != null) {
            return uuid;
        }
        String itemId = RelayJson.text(row, "_id", "id");
        return itemId == null ? null : actorUuid + ".Item." + itemId;
    }

    private static String type(JsonNode row) {
        String value = RelayJson.text(row, "type");
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static String hp(JsonNode row) {
        JsonNode hp = row.path("hp");
        if (!hp.isObject() || !hp.has("value")) {
            return null;
        }
        return "HP " + hp.path("value").asInt() + "/" + hp.path("max").asInt();
    }

    private static String detail(String first, String second) {
        if (first == null || first.isBlank()) {
            return second;
        }
        if (second == null || second.isBlank()) {
            return first;
        }
        return first + " — " + second;
    }
}
