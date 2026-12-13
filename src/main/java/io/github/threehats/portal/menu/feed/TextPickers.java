package io.github.threehats.portal.menu.feed;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The typed inputs that a list can fill instead.
 *
 * <p>The overlay marks a parameter as {@code "from": "text"} when the relay takes free text.
 * Many of those values are not free text at all. They are a document uuid, a token name, a
 * spell name or an audio file path, and the relay can name every one of them. Asking a
 * Discord user to type {@code ZpXwBfEuJIusbcxA} is asking them to fail.
 *
 * <p>This table is the engine answer to that. {@code RegistryCatalog} reads it while it
 * builds a form: a text field whose name appears here becomes a picker over the named feed.
 * An overlay entry with {@code "from": "pick"} wins, because this table only ever sees a
 * field that arrived as text.
 *
 * <p>The overlay names a picker for every parameter that the table covers today, so the
 * table changes nothing on its own. It stays as the default for the next one: the key is a
 * parameter name, thus a new relay operation that takes a {@code uuid} or a
 * {@code targetName} gets the list before anyone edits the overlay, and a required
 * parameter that the overlay forgets gets it as well.
 *
 * <p>Two levels of match, most exact first:
 *
 * <ol>
 *   <li>{@code capabilityId#parameter}: one capability only. Use this when the same name
 *       means different things: {@code src} is an audio path on Play sound and an image
 *       path on Show image.</li>
 *   <li>{@code parameter}: every capability that takes the name.</li>
 * </ol>
 *
 * <p>A picker is never a cage. The picker screen carries a "Type it instead" control, so a
 * GM who holds the id, and a value that the feed does not list, both still work. That is
 * why a name can move to a picker without the overlay saying so.
 */
public final class TextPickers {

    private TextPickers() {}

    /** The feed of one parameter name, for every capability that takes it. */
    private static final Map<String, String> BY_NAME = byName();

    /** The feed of one parameter of one capability. The key is {@code id#parameter}. */
    private static final Map<String, String> BY_CAPABILITY = byCapability();

    /**
     * The picker feed for one typed parameter, or null when the user still types it.
     *
     * @param capabilityId the {@code operationId}
     * @param parameter    the wire name of the parameter
     */
    public static String sourceFor(String capabilityId, String parameter) {
        if (parameter == null) {
            return null;
        }
        String exact = capabilityId == null ? null : BY_CAPABILITY.get(capabilityId + "#" + parameter);
        return exact != null ? exact : BY_NAME.get(parameter);
    }

    /** Every parameter name that gets a picker, with its feed. A test reads this. */
    public static Map<String, String> byNameRules() {
        return BY_NAME;
    }

    /** Every capability parameter that gets a picker, with its feed. A test reads this. */
    public static Map<String, String> byCapabilityRules() {
        return BY_CAPABILITY;
    }

    private static Map<String, String> byName() {
        Map<String, String> out = new LinkedHashMap<>();
        // A bare document uuid. No reader types one.
        out.put("uuid", RelayPickerFeeds.DOCUMENTS);
        // The relay matches a token by name on every canvas operation that takes one.
        out.put("targetName", RelayPickerFeeds.SCENE_TOKEN_NAMES);
        out.put("originName", RelayPickerFeeds.SCENE_TOKEN_NAMES);
        // The sheet of the invoking user, which is the actor these capabilities act on.
        out.put("spellName", RelayPickerFeeds.ACTOR_SPELL_NAMES);
        return Map.copyOf(out);
    }

    private static Map<String, String> byCapability() {
        Map<String, String> out = new LinkedHashMap<>();
        // "src" is an audio path on these two, and an image or a document path elsewhere.
        out.put("post_play_sound#src", RelayPickerFeeds.SOUNDS);
        out.put("post_stop_sound#src", RelayPickerFeeds.SOUNDS);
        return Map.copyOf(out);
    }
}
