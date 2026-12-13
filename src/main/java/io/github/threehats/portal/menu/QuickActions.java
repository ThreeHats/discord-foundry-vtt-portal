package io.github.threehats.portal.menu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Which capabilities a hub landing screen shows as a button.
 *
 * <p>A landing screen keeps every action of the hub behind the "More actions…" select. That
 * select is correct but slow: a table draw took a command, a group, an action and a page
 * before the user reached the list. A capability that the overlay marks as quick therefore
 * gets a button on the landing screen as well, and the user reaches it with one click.
 *
 * <p>Two fields of an overlay entry drive this:
 *
 * <pre>{@code
 * "post_tables_tableId_roll": {
 *   "hub": "roll", "group": "Tables", "label": "Roll on a table",
 *   "quick": true,      // draw a button on the landing screen of the hub
 *   "order": 10         // where the button sits. A lower number comes first
 * }
 * }</pre>
 *
 * <p>Both fields are optional. An entry with no {@code quick} field gets no button, so the
 * screen of a hub with no marked entry does not change. An entry with no {@code order} sits
 * after every entry that names one, in registry order.
 *
 * <p>The class reads the overlay document itself rather than the registry types. The
 * registry package owns the parse of every field it knows, and this menu-side fact belongs
 * to the menu. The read happens one time, on the first call.
 *
 * <p>A button is not a second way past the rules. {@code RegistryCatalog} keeps only the
 * marked entries that the reader already sees, so the access level, the granted scopes and
 * the world system hide a button exactly as they hide a menu row. See
 * {@link RegistryCatalog#quick}.
 */
public final class QuickActions {

    private static final Logger log = Logger.getLogger(QuickActions.class);

    /** Classpath location of the overlay document. */
    public static final String RESOURCE = "capabilities/overlay.json";

    /** The overlay field that marks an entry for a landing screen button. */
    public static final String QUICK_FIELD = "quick";

    /** The overlay field that sorts the buttons. A lower number comes first. */
    public static final String ORDER_FIELD = "order";

    /** The sort value of an entry that names no order. It sits after every numbered one. */
    public static final int LAST = Integer.MAX_VALUE;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static volatile Map<String, Integer> marked;

    private QuickActions() {}

    /**
     * True when the overlay marks the capability for a landing screen button.
     *
     * @param capabilityId the {@code operationId}
     */
    public static boolean isQuick(String capabilityId) {
        return capabilityId != null && all().containsKey(capabilityId);
    }

    /**
     * Where the button of one capability sits. A lower number comes first.
     *
     * <p>An entry that names no order gives {@value #LAST}, so it follows every entry that
     * names one. A capability that the overlay does not mark also gives {@value #LAST}, and
     * the caller drops it with {@link #isQuick} before it sorts.
     */
    public static int order(String capabilityId) {
        Integer found = capabilityId == null ? null : all().get(capabilityId);
        return found == null ? LAST : found;
    }

    /** Every marked capability id, with its order. A test and a log line read this. */
    public static Map<String, Integer> all() {
        Map<String, Integer> found = marked;
        if (found == null) {
            synchronized (QuickActions.class) {
                found = marked;
                if (found == null) {
                    found = parse(read());
                    marked = found;
                    log.infof("Quick actions: %d overlay entries carry \"%s\"", found.size(),
                        QUICK_FIELD);
                }
            }
        }
        return found;
    }

    /**
     * Reads the marks out of an overlay document.
     *
     * <p>The method is public so a test can feed a fixture and prove the shape without the
     * real overlay file.
     *
     * @param json the overlay document, or null
     * @return the marked ids with their order, in document order
     */
    public static Map<String, Integer> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode root = MAPPER.readTree(json);
            JsonNode entries = root.get("capabilities");
            JsonNode source = entries != null && entries.isObject() ? entries : root;
            Map<String, Integer> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : source.properties()) {
                JsonNode value = entry.getValue();
                if (!value.isObject() || !value.path(QUICK_FIELD).asBoolean(false)) {
                    continue;
                }
                JsonNode order = value.get(ORDER_FIELD);
                out.put(entry.getKey(), order != null && order.isNumber() ? order.asInt() : LAST);
            }
            // Not Map.copyOf: that drops the order, and the document order is the
            // tie break between two entries that name the same order.
            return Collections.unmodifiableMap(out);
        } catch (IOException | RuntimeException e) {
            log.errorf(e, "An overlay document is not usable, so no hub shows a quick action"
                + " button. The document that failed is normally %s", RESOURCE);
            return Map.of();
        }
    }

    /** Drops the parsed marks, so the next call reads the document again. For a test. */
    public static void reset() {
        marked = null;
    }

    private static String read() {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = QuickActions.class.getClassLoader();
        }
        try (InputStream in = loader.getResourceAsStream(RESOURCE)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.errorf(e, "Failed to read %s from the classpath", RESOURCE);
            return null;
        }
    }
}
