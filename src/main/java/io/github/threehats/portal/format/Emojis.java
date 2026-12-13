package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Icon;
import net.dv8tion.jda.api.entities.emoji.ApplicationEmoji;
import org.jboss.logging.Logger;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The icon set of the bot, as Discord application emojis.
 *
 * The icons come from game-icons.net. {@code tools/build-emoji.py} selects them, paints
 * them in one mid-tone color and writes {@code /emoji/manifest.json} plus one 128 by 128
 * PNG for each. ATTRIBUTION.md credits every artist.
 *
 * {@link #sync(JDA, boolean)} runs once at start-up. It reads the emojis that the
 * application owns and uploads the missing ones. Discord permits 2000 application emojis,
 * and this set uses fewer than 200.
 *
 * Every lookup returns "" when the emoji is not available. Thus an embed that uses an
 * icon still renders correctly before the first sync, and after a failed upload.
 */
public final class Emojis {

    private static final Logger log = Logger.getLogger(Emojis.class);

    /** One icon of the manifest. */
    public record IconDef(String key, String category, String name, String source,
                          String title, String author, String license) {}

    private static final Map<String, IconDef> CATALOG = load();
    private static final Map<String, String> MENTIONS = new ConcurrentHashMap<>();

    /**
     * The names that Foundry and the dnd5e system use, where they differ from the
     * manifest key. The spell schools arrive as three-letter codes.
     */
    private static final Map<String, String> ALIASES = Map.ofEntries(
        Map.entry("item/feat", "feature"),
        Map.entry("item/race", "species"),
        Map.entry("item/backpack", "container"),
        Map.entry("item/loot_container", "container"),
        Map.entry("school/abj", "abjuration"),
        Map.entry("school/con", "conjuration"),
        Map.entry("school/div", "divination"),
        Map.entry("school/enc", "enchantment"),
        Map.entry("school/evo", "evocation"),
        Map.entry("school/ill", "illusion"),
        Map.entry("school/nec", "necromancy"),
        Map.entry("school/trs", "transmutation"),
        Map.entry("condition/dead_outline", "dead"),
        Map.entry("condition/exhaustion_1", "exhaustion"),
        Map.entry("condition/exhaustion_2", "exhaustion"),
        Map.entry("condition/exhaustion_3", "exhaustion"),
        Map.entry("condition/exhaustion_4", "exhaustion"),
        Map.entry("condition/exhaustion_5", "exhaustion"),
        Map.entry("condition/exhaustion_6", "exhaustion"));

    private Emojis() {}

    private static Map<String, IconDef> load() {
        Map<String, IconDef> out = new LinkedHashMap<>();
        try (InputStream in = Emojis.class.getResourceAsStream("/emoji/manifest.json")) {
            if (in == null) {
                log.warn("No /emoji/manifest.json on the classpath. The bot shows no icons.");
                return out;
            }
            JsonNode root = new ObjectMapper().readTree(in);
            for (JsonNode n : root.path("icons")) {
                IconDef def = new IconDef(
                    n.path("key").asText(), n.path("category").asText(), n.path("name").asText(),
                    n.path("source").asText(), n.path("title").asText(),
                    n.path("author").asText(), n.path("license").asText());
                out.put(def.category() + "/" + def.key(), def);
            }
        } catch (Exception e) {
            log.warnf("Could not read the icon manifest: %s", e.getMessage());
        }
        return Collections.unmodifiableMap(out);
    }

    /**
     * Reads the application emojis and uploads the missing ones. This blocks, thus the
     * caller must run it on a worker thread. Set {@code upload} to false to use only the
     * emojis that the application already owns.
     */
    public static void sync(JDA jda, boolean upload) {
        if (CATALOG.isEmpty()) return;
        try {
            for (ApplicationEmoji e : jda.retrieveApplicationEmojis().complete()) {
                MENTIONS.put(e.getName(), e.getFormatted());
            }
            log.infof("The application owns %d emojis. The icon set needs %d.", MENTIONS.size(), CATALOG.size());

            List<IconDef> missing = new ArrayList<>();
            for (IconDef def : CATALOG.values()) {
                if (!MENTIONS.containsKey(def.name())) missing.add(def);
            }
            if (missing.isEmpty()) return;
            if (!upload) {
                log.infof("%d icons are not uploaded. Set BOT_EMOJI_UPLOAD=true to upload them.", missing.size());
                return;
            }

            int done = 0, failed = 0;
            for (IconDef def : missing) {
                try (InputStream png = Emojis.class.getResourceAsStream("/emoji/png/" + def.name() + ".png")) {
                    if (png == null) { failed++; continue; }
                    ApplicationEmoji created = jda.createApplicationEmoji(def.name(), Icon.from(png)).complete();
                    MENTIONS.put(created.getName(), created.getFormatted());
                    done++;
                } catch (Exception e) {
                    failed++;
                    log.debugf("Could not upload the icon %s: %s", def.name(), e.getMessage());
                }
            }
            log.infof("Uploaded %d icons, %d failed.", done, failed);
        } catch (Exception e) {
            log.warnf("Could not sync the icon set: %s. The bot shows text labels instead.", e.getMessage());
        }
    }

    /**
     * The {@code <:name:id>} reference of one icon, or "" if the emoji is not available.
     * The key accepts any of "poisoned", "Poisoned", "cover-half" and "coverHalf".
     */
    public static String of(String category, String key) {
        if (category == null || key == null) return "";
        String normalized = normalize(key);
        String alias = ALIASES.get(category + "/" + normalized);
        IconDef def = CATALOG.get(category + "/" + (alias != null ? alias : normalized));
        if (def == null) return "";
        String mention = MENTIONS.get(def.name());
        return mention == null ? "" : mention;
    }

    /** The icon plus one trailing space, or "" when there is no icon. Use it as a label prefix. */
    public static String prefix(String category, String key) {
        String e = of(category, key);
        return e.isEmpty() ? "" : e + " ";
    }

    public static String condition(String key) { return of("condition", key); }
    public static String damage(String key)    { return of("damage", key); }
    public static String ability(String key)   { return of("ability", key); }
    public static String skill(String key)     { return of("skill", key); }
    public static String school(String key)    { return of("school", key); }
    public static String item(String key)      { return of("item", key); }
    public static String rarity(String key)    { return of("rarity", key); }
    public static String currency(String key)  { return of("currency", key); }
    public static String die(String key)       { return of("die", key); }

    /** The face that a die shows, for example {@code face(20, 17)}. "" if there is no icon. */
    public static String face(int sides, int value) { return of("face", "d" + sides + "_" + value); }
    public static String activity(String key)  { return of("activity", key); }
    public static String creature(String key)  { return of("creature", key); }
    public static String clazz(String key)     { return of("class", key); }
    public static String ui(String key)        { return of("ui", key); }

    /** The catalog, for the credits page. */
    public static Map<String, IconDef> catalog() { return CATALOG; }

    /** How many icons of the set are available right now. */
    public static int available() {
        int n = 0;
        for (IconDef def : CATALOG.values()) {
            if (MENTIONS.containsKey(def.name())) n++;
        }
        return n;
    }

    /**
     * Turns a Foundry status id into a manifest key: "coverHalf" and "cover-half" both
     * give "cover_half".
     */
    static String normalize(String key) {
        String s = key.trim().replace('-', '_').replace(' ', '_');
        StringBuilder sb = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isUpperCase(c) && i > 0 && sb.charAt(sb.length() - 1) != '_') sb.append('_');
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }
}
