package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import net.dv8tion.jda.api.EmbedBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Draws the combatant roster and the condition labels for it. The /encounter
 * panel, the SSE encounter tracker, and the character sheet all use it.
 */
public final class EncounterEmbeds {

    /**
     * The longest roster that a panel draws.
     *
     * <p>An embed description holds 4096 characters, and a Components V2 text display holds
     * 4000. The roster goes into both, thus the smaller limit applies, less the room that
     * the notice of a cut roster needs.
     */
    private static final int MAX_ROSTER = 3800;

    private EncounterEmbeds() {}

    /**
     * Combatant roster embed. The caller supplies the title.
     *
     * <p>This method draws each row and each hit point value that it gets. Thus the encounter
     * must be the answer of Foundry for the Foundry user who reads the roster, or the result
     * of {@link #publicView}. The GM view is for a GM only.
     */
    public static EmbedBuilder roster(JsonNode encounter, String title) {
        EmbedBuilder eb = EmbedFactory.base(title, EmbedFactory.COLOR_WARN);
        // A null currentCombatantId means that the reader cannot see the active combatant.
        // Then no row gets the turn marker.
        boolean hasCurrentId = encounter.has("currentCombatantId");
        String currentId = encounter.path("currentCombatantId").asText(null);
        List<JsonNode> ordered = ordered(encounter);
        JsonNode current = hasCurrentId ? null : atTurn(encounter, ordered);

        StringBuilder sb = new StringBuilder();
        for (JsonNode c : ordered) {
            String name = EmbedFactory.text(c, "name", EmbedFactory.text(c, "tokenName", "?"));
            // An initiative of 0 or below is a real roll. Only a combatant that did not
            // roll has no number.
            JsonNode initiative = c.path("initiative");
            int hpCur = EmbedFactory.asInt(c.path("hp"), "value", -1);
            int hpMax = EmbedFactory.asInt(c.path("hp"), "max", -1);
            boolean defeated = c.path("defeated").asBoolean(false);
            boolean isCurrent = hasCurrentId
                ? currentId != null && currentId.equals(c.path("id").asText(null))
                : c == current;

            String conditions = conditionLabels(c.path("conditions"));
            String prefix = isCurrent ? Glyphs.TURN_CURRENT : Glyphs.TURN_IDLE;
            sb.append(prefix).append("**").append(Markdown.escape(name)).append("**");
            if (initiative.isNumber()) sb.append(" *(").append(initiative.asInt()).append(")*");
            // Only the event stream sends playerOwned, and it sends the GM view. A row that
            // the field marks as not a player character shows no hit points. publicView
            // removes those hit points already. This test is a second guard for a caller
            // that gives the event with no publicView.
            boolean showHp = !c.has("playerOwned") || c.path("playerOwned").asBoolean(false);
            if (showHp && hpCur >= 0 && hpMax > 0) sb.append(" ").append(EmbedFactory.hpBar(hpCur, hpMax));
            if (defeated) sb.append(" *(defeated)*");
            if (!conditions.isEmpty()) sb.append(" ").append(conditions);
            sb.append("\n");
        }
        eb.setDescription(ordered.isEmpty() ? "No combatants." : fit(sb.toString(), ordered.size()));
        return eb;
    }

    /**
     * The encounter as every member of a channel can see it.
     *
     * <p>The event stream, and a list call with no Foundry user, give the GM view. The result
     * has no combatant with {@code hidden: true}. A combatant keeps its hit points only when
     * the field {@code playerOwned} marks it as a player character, thus a row with no such
     * field has no hit points. When the turn is on a hidden combatant, the result names no
     * active combatant.
     */
    public static JsonNode publicView(JsonNode encounter) {
        if (!encounter.isObject()) return encounter;
        JsonNode active = activeCombatant(encounter);
        ObjectNode view = ((ObjectNode) encounter).objectNode();
        view.setAll((ObjectNode) encounter);
        ArrayNode shown = view.putArray("combatants");
        for (JsonNode c : ordered(encounter)) {
            if (isHidden(c) || !c.isObject()) continue;
            ObjectNode row = c.deepCopy();
            if (!row.path("playerOwned").asBoolean(false)) row.remove("hp");
            shown.add(row);
        }
        // The turn index counts the hidden combatants also, thus the id replaces it.
        view.remove("turn");
        String activeId = active == null || isHidden(active) ? null : active.path("id").asText(null);
        view.put("currentCombatantId", activeId);
        return view;
    }

    /** The combatant whose turn it is in the GM view, or null. */
    public static JsonNode activeCombatant(JsonNode encounter) {
        List<JsonNode> ordered = ordered(encounter);
        if (!encounter.has("currentCombatantId")) return atTurn(encounter, ordered);
        String currentId = encounter.path("currentCombatantId").asText(null);
        for (JsonNode c : ordered) {
            if (currentId != null && currentId.equals(c.path("id").asText(null))) return c;
        }
        return null;
    }

    /** True when Foundry hides the combatant from the players. */
    public static boolean isHidden(JsonNode combatant) {
        return combatant.path("hidden").asBoolean(false);
    }

    /**
     * The combatants in turn order.
     *
     * <p>A list answer with currentCombatantId, and an event with combatantVisibility, hold
     * the combatants in the turn order of Foundry. The turn index of an event counts in that
     * order, and a game system can put ties in its own order. Thus the order stays as it is.
     * An older module sent document order and only a turn index. For that module, the sort
     * is the default order of Foundry: initiative descending, then ties by id.
     */
    private static List<JsonNode> ordered(JsonNode encounter) {
        List<JsonNode> ordered = new ArrayList<>();
        encounter.path("combatants").forEach(ordered::add);
        if (!inTurnOrder(encounter)) {
            ordered.sort(Comparator
                .comparingDouble((JsonNode c) -> c.path("initiative").isNumber()
                    ? -c.path("initiative").asDouble() : Double.MAX_VALUE)
                .thenComparing(c -> c.path("id").asText("")));
        }
        return ordered;
    }

    /** True when the module sent the combatants in the turn order of Foundry. */
    private static boolean inTurnOrder(JsonNode encounter) {
        return encounter.has("currentCombatantId") || encounter.path("combatantVisibility").asBoolean(false);
    }

    /** The combatant at the turn index, or null when the index points at none. */
    private static JsonNode atTurn(JsonNode encounter, List<JsonNode> ordered) {
        int turn = encounter.path("turn").asInt(0);
        return turn >= 0 && turn < ordered.size() ? ordered.get(turn) : null;
    }

    /**
     * Cuts the roster to the length that a message holds.
     *
     * <p>An encounter has no limit on its combatants, and a row with conditions is long. A
     * description that grows past the limit makes the whole panel fail to draw, thus a long
     * roster loses its last rows and says so. The turn marker sits in the rows that stay,
     * because the roster is sorted by turn order.
     */
    private static String fit(String roster, int total) {
        if (roster.length() <= MAX_ROSTER) {
            return roster;
        }
        String notice = "\n*…and more. The roster holds " + total + " combatants.*";
        int room = MAX_ROSTER - notice.length();
        int cut = roster.lastIndexOf('\n', room);
        return roster.substring(0, cut < 0 ? room : cut) + notice;
    }

    /**
     * The conditions of a combatant. A roster row is dense. Thus a condition with an icon
     * shows the icon only, and a condition without one shows its name. An empty array
     * gives an empty string.
     */
    public static String conditionLabels(JsonNode conditions) {
        if (!conditions.isArray() || conditions.isEmpty()) return "";
        StringBuilder icons = new StringBuilder();
        StringBuilder words = new StringBuilder();
        for (JsonNode cond : conditions) {
            String label = EmbedFactory.text(cond, "name", EmbedFactory.text(cond, "id", ""));
            if (label.isBlank()) continue;
            String icon = Emojis.condition(conditionKey(cond));
            if (!icon.isEmpty()) {
                icons.append(icon);
            } else {
                if (words.length() > 0) words.append(", ");
                words.append(label);
            }
        }
        if (icons.length() == 0 && words.length() == 0) return "";
        if (words.length() == 0) return icons.toString();
        String text = "*[" + words + "]*";
        return icons.length() == 0 ? text : icons + " " + text;
    }

    /** The manifest key of a condition. The Foundry id is stabler than the display name. */
    public static String conditionKey(JsonNode cond) {
        String id = EmbedFactory.text(cond, "id", "");
        return id.isBlank() ? EmbedFactory.text(cond, "name", "") : id;
    }

}
