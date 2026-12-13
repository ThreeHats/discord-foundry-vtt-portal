package io.github.threehats.portal.menu;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The match behind every autocomplete list of the bot.
 *
 * <p>Discord gives the bot 3 seconds to answer an autocomplete request and takes at most
 * {@value #MAX_CHOICES} choices. The match therefore reads only the registry text that the
 * bot already holds in memory: the label, the group, the hub and the summary. It sends no
 * request to the relay.
 *
 * <p>The caller supplies the list. {@link #merge} builds it from two sources: the relay
 * capabilities of {@link RegistryCatalog#all}, and the {@link LocalAction} rows that the
 * hubs declare. Both sources pass the same filter, which reads the access level, the granted
 * scopes and the world system. One filter therefore governs the menu and the commands, and no
 * {@code action} option can offer an action that the menu hides.
 *
 * <p>{@code /do} searches every hub. A hub command searches its own hub, and it gets that
 * list from {@link #inHub}. Both then call the same rank, so the bot holds one matcher and
 * not two.
 *
 * <p>The order puts the closest match first:
 *
 * <ol>
 *   <li>the label starts with the text</li>
 *   <li>a word of the label starts with the text</li>
 *   <li>the group, the hub id or the hub title starts with the text</li>
 *   <li>the label holds the text</li>
 *   <li>the group, the hub title or the summary holds the text</li>
 * </ol>
 *
 * <p>Inside one rank the list keeps the menu order, which is hub, then group, then label.
 * The user therefore reads a stable list, and the same text always gives the same first
 * entry.
 */
public final class CapabilitySearch {

    private CapabilitySearch() {}

    /** The number of choices that Discord shows for one autocomplete request. */
    public static final int MAX_CHOICES = 25;

    /** The longest choice name that Discord accepts. */
    public static final int MAX_NAME_LENGTH = 100;

    /** The weakest rank that {@link #best} opens: the label holds the text. See the class comment. */
    private static final int WEAKEST_RANK_TO_OPEN = 3;

    /** The text between the label and the place, in a choice name. */
    private static final String SEPARATOR = " — ";

    /**
     * How much of the place a choice name shows.
     *
     * <p>A list that spans the hubs must name the hub, because two hubs can hold the same
     * group name. A list inside one hub does not, because the user already read the hub in
     * the command they typed.
     */
    public enum Place {

        /** The hub command and the group, for example {@code /sheet · Checks}. */
        HUB_AND_GROUP,

        /**
         * The label alone, for example {@code Skill check}. The group follows the label only
         * when another entry of the list holds the same label.
         */
        LABEL
    }

    /**
     * One row of the autocomplete list.
     *
     * @param name  the text the user reads, for example {@code Skill check — /sheet · Checks}
     * @param value the {@code operationId}, or the local action id, that the command gets on
     *              submit
     */
    public record Suggestion(String name, String value) {

        public Suggestion {
            if (name != null && name.length() > MAX_NAME_LENGTH) {
                name = name.substring(0, MAX_NAME_LENGTH - 1) + "…";
            }
        }
    }

    /**
     * The best matches for what the user typed.
     *
     * <p>An empty text gives a spread across the hubs rather than the first 25 entries of
     * one hub. The user then reads what the bot can do before they know a name to type.
     *
     * @param all   every action the user may run, in menu order
     * @param typed what the user typed, which can be empty or null
     * @param limit how many rows to give back, at most {@value #MAX_CHOICES}
     */
    public static List<Suggestion> rank(List<? extends MenuAction> all, String typed, int limit) {
        return rank(all, typed, limit, Place.HUB_AND_GROUP);
    }

    /**
     * The best matches for what the user typed, with a chosen name style.
     *
     * @param place how much of the place each choice name shows
     */
    public static List<Suggestion> rank(List<? extends MenuAction> all, String typed, int limit,
                                        Place place) {
        int cap = Math.min(Math.max(limit, 0), MAX_CHOICES);
        if (all == null || all.isEmpty() || cap == 0) {
            return List.of();
        }
        Set<String> tied = place == Place.LABEL ? tiedLabels(all) : Set.of();
        String needle = typed == null ? "" : typed.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return spread(all, cap, place, tied);
        }
        List<List<MenuAction>> ranks = new ArrayList<>();
        for (int i = 0; i <= 4; i++) {
            ranks.add(new ArrayList<>());
        }
        for (MenuAction cv : all) {
            int rank = rankOf(cv, needle);
            if (rank >= 0) {
                ranks.get(rank).add(cv);
            }
        }
        List<Suggestion> out = new ArrayList<>(cap);
        for (List<MenuAction> rank : ranks) {
            for (MenuAction cv : rank) {
                if (out.size() >= cap) {
                    return List.copyOf(out);
                }
                out.add(new Suggestion(name(cv, place, tied), cv.id()));
            }
        }
        return List.copyOf(out);
    }

    /**
     * The one list of everything that this reader can ask for.
     *
     * <p>The list holds the relay capabilities and the bot controls together, in menu order:
     * per hub, the local actions of that hub first and its capabilities after. A hub declares
     * its controls once, and the panel, {@code /do} and the {@code action} option of the hub
     * command all read that one declaration.
     *
     * <p>The method filters the local actions with {@link MenuAction#visibleTo}, which is the
     * rule that the catalog already applied to the capabilities. A player therefore never
     * reads a GM control. The rule is not the boundary: every handler tests the access level
     * again, because a value comes back from the client and a user can replay one.
     *
     * @param capabilities the filtered registry list, from {@link RegistryCatalog#all}
     * @param local        every local action that the hubs declare, filtered or not
     * @param ctx          what the menu knows about the reader
     */
    public static List<MenuAction> merge(List<? extends MenuAction> capabilities,
                                         List<? extends MenuAction> local, MenuContext ctx) {
        List<MenuAction> out = new ArrayList<>();
        for (MenuHub hub : MenuHub.values()) {
            if (local != null) {
                for (MenuAction action : local) {
                    if (action.hub() == hub && action.visibleTo(ctx)) {
                        out.add(action);
                    }
                }
            }
            if (capabilities != null) {
                for (MenuAction capability : capabilities) {
                    if (capability.hub() == hub) {
                        out.add(capability);
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    /**
     * The entries of one hub, in menu order.
     *
     * <p>A hub command scopes its {@code action} option with this method and then calls the
     * same rank that {@code /do} calls. The access, scope and system filter already ran on
     * the list that the caller holds, so this method only narrows the hub and can never
     * widen what a user reaches.
     */
    public static List<MenuAction> inHub(List<? extends MenuAction> all, MenuHub hub) {
        if (all == null || hub == null) {
            return List.of();
        }
        List<MenuAction> out = new ArrayList<>();
        for (MenuAction cv : all) {
            if (cv.hub() == hub) {
                out.add(cv);
            }
        }
        return List.copyOf(out);
    }

    /**
     * The best match for what the user typed, or null when nothing matches.
     *
     * <p>The caller opens the answer, and an action with no input then runs at once. Thus
     * the last rank does not count here: text that only a group, a hub title or a summary
     * holds does not name an action. {@link #rank} still lists such an entry as a near match.
     */
    public static MenuAction best(List<? extends MenuAction> all, String typed) {
        if (all == null || all.isEmpty()) {
            return null;
        }
        String needle = typed == null ? "" : typed.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return null;
        }
        MenuAction found = null;
        int bestRank = Integer.MAX_VALUE;
        for (MenuAction cv : all) {
            if (cv.id().equalsIgnoreCase(needle)) {
                return cv;
            }
            int rank = rankOf(cv, needle);
            if (rank >= 0 && rank <= WEAKEST_RANK_TO_OPEN && rank < bestRank) {
                bestRank = rank;
                found = cv;
            }
        }
        return found;
    }

    /** The text of one row: the label, then where the menu keeps the action. A test reads this. */
    public static Suggestion suggest(MenuAction cv) {
        return new Suggestion(name(cv), cv.id());
    }

    /**
     * The choice name of one capability, for example {@code Skill check — /sheet · Checks}.
     * A test reads this.
     */
    public static String name(MenuAction cv) {
        return name(cv, Place.HUB_AND_GROUP, Set.of());
    }

    /**
     * The choice name of one capability, with a chosen name style.
     *
     * @param tied the lower case labels that more than one entry of the list holds
     */
    private static String name(MenuAction cv, Place place, Set<String> tied) {
        String group = cv.group() == null || cv.group().isBlank() ? null : cv.group();
        if (place == Place.LABEL && !tied.contains(lower(cv.label()))) {
            return cv.label();
        }
        String where = place == Place.LABEL
            ? (group == null ? cv.hub().title() : group)
            : (group == null ? cv.hub().command() : cv.hub().command() + " · " + group);
        String label = cv.label();
        int room = MAX_NAME_LENGTH - SEPARATOR.length() - where.length();
        if (room > 4 && label.length() > room) {
            label = label.substring(0, room - 1) + "…";
        }
        return label + SEPARATOR + where;
    }

    /**
     * How close one entry is to the text, or -1 for no match.
     *
     * <p>A lower number is a closer match. See the class comment for the five ranks.
     */
    private static int rankOf(MenuAction cv, String needle) {
        String label = lower(cv.label());
        String group = lower(cv.group());
        String hub = lower(cv.hub().id());
        String hubTitle = lower(cv.hub().title());
        String summary = lower(cv.summary());

        if (label.startsWith(needle)) {
            return 0;
        }
        if (wordStartsWith(label, needle)) {
            return 1;
        }
        if (group.startsWith(needle) || hub.startsWith(needle) || hubTitle.startsWith(needle)) {
            return 2;
        }
        if (label.contains(needle)) {
            return 3;
        }
        if (group.contains(needle) || hubTitle.contains(needle) || summary.contains(needle)) {
            return 4;
        }
        return -1;
    }

    /** True when a word of the text starts with the needle. */
    private static boolean wordStartsWith(String text, String needle) {
        int at = text.indexOf(needle);
        while (at > 0) {
            if (!Character.isLetterOrDigit(text.charAt(at - 1))) {
                return true;
            }
            at = text.indexOf(needle, at + 1);
        }
        return false;
    }

    /**
     * A first list that shows the width of what the user can reach.
     *
     * <p>The method takes one entry from each block in turn until the list is full. A list
     * that spans the hubs blocks by hub, so {@code /do} with no text reads the width of the
     * bot instead of the first 25 actions of one hub. A list inside one hub blocks by group
     * instead, so {@code /world} with no text reads Scenes, Macros, Tables and Time rather
     * than 25 rows of Canvas.
     */
    private static List<Suggestion> spread(List<? extends MenuAction> all, int limit, Place place,
                                           Set<String> tied) {
        List<List<MenuAction>> blocks = blocks(all);
        List<Suggestion> out = new ArrayList<>(limit);
        for (int round = 0; out.size() < limit; round++) {
            boolean added = false;
            for (List<MenuAction> block : blocks) {
                if (round >= block.size()) {
                    continue;
                }
                out.add(new Suggestion(name(block.get(round), place, tied), block.get(round).id()));
                added = true;
                if (out.size() >= limit) {
                    break;
                }
            }
            if (!added) {
                break;
            }
        }
        return List.copyOf(out);
    }

    /** The list split by hub, or by group when every entry sits in one hub. */
    private static List<List<MenuAction>> blocks(List<? extends MenuAction> all) {
        List<List<MenuAction>> byHub = new ArrayList<>();
        for (MenuHub hub : MenuHub.values()) {
            List<MenuAction> of = new ArrayList<>();
            for (MenuAction cv : all) {
                if (cv.hub() == hub) {
                    of.add(cv);
                }
            }
            if (!of.isEmpty()) {
                byHub.add(of);
            }
        }
        if (byHub.size() > 1) {
            return byHub;
        }
        List<List<MenuAction>> byGroup = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (MenuAction cv : all) {
            if (seen.contains(cv.group())) {
                continue;
            }
            seen.add(cv.group());
            List<MenuAction> of = new ArrayList<>();
            for (MenuAction other : all) {
                if (other.group().equals(cv.group())) {
                    of.add(other);
                }
            }
            byGroup.add(of);
        }
        return byGroup;
    }

    /** The lower case labels that more than one entry of the list holds. */
    private static Set<String> tiedLabels(List<? extends MenuAction> all) {
        Set<String> seen = new HashSet<>();
        Set<String> tied = new HashSet<>();
        for (MenuAction cv : all) {
            if (!seen.add(lower(cv.label()))) {
                tied.add(lower(cv.label()));
            }
        }
        return tied;
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
