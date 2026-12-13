package io.github.threehats.portal.menu;

import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.interaction.ComponentView;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.separator.Separator;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * A paged and searchable list for Discord.
 *
 * <p>A select menu holds 25 options. A real character in a live world holds 113 items, 41
 * of them feats and 36 of them spells. This class pages the list, states the
 * position on every page, and opens a search modal that filters the whole list on the bot.
 *
 * <p>Every list screen of the menu goes through this class, the group list and the
 * capability list included. One paging rule therefore governs the whole menu.
 */
public final class Picker {

    private Picker() {}

    /** The number of rows on one page. It is the Discord option limit. */
    public static final int PAGE_SIZE = Modals.MAX_OPTIONS;

    /** The longest text that a select option label holds. */
    public static final int MAX_LABEL_LENGTH = 100;

    /**
     * One page of a filtered list.
     *
     * @param items     the rows of this page, at most {@link #PAGE_SIZE}
     * @param index     the page number, counted from 0
     * @param pageCount how many pages the filtered list needs, 1 or more
     * @param matches   how many rows the filter kept
     * @param total     how many rows the source gave
     * @param search    the search text, or null when no search is active
     * @param offset    the position of the first row of this page in the filtered list
     */
    public record Page(List<PickerItem> items, int index, int pageCount, int matches, int total,
                       String search, int offset) {

        /** True when a previous page exists. */
        public boolean hasPrev() {
            return index > 0;
        }

        /** True when a next page exists. */
        public boolean hasNext() {
            return index < pageCount - 1;
        }

        /** True when the filter kept nothing. */
        public boolean isEmpty() {
            return items.isEmpty();
        }

        /** True when a search text is active. */
        public boolean searching() {
            return search != null;
        }

        /**
         * The line that states where the user stands.
         *
         * <p>The line always names the total. The user therefore reads that the list holds
         * more than the page shows.
         */
        public String indicator() {
            if (isEmpty()) {
                return searching()
                    ? "No entry matches `" + search + "`. The list holds " + total + " entries."
                    : "The list holds no entry.";
            }
            String position = "Page " + (index + 1) + " of " + pageCount
                + " — " + (offset + 1) + " to " + (offset + items.size());
            if (searching()) {
                return position + " of " + matches + " matches, out of " + total + " entries,"
                    + " for `" + search + "`.";
            }
            return position + " of " + total + ".";
        }
    }

    /**
     * Keeps the rows that the search text matches.
     *
     * <p>The match reads the label, the detail and the id, and it ignores case. A row whose
     * label starts with the text comes first, so an exact name rises to the top of page 1.
     * The order inside each of the two blocks stays as the source gave it.
     *
     * @param search the text, or null for no filter
     */
    public static List<PickerItem> filter(List<PickerItem> all, String search) {
        if (all == null) {
            return List.of();
        }
        if (search == null || search.isBlank()) {
            return List.copyOf(all);
        }
        String needle = search.trim().toLowerCase(Locale.ROOT);
        List<PickerItem> starts = new ArrayList<>();
        List<PickerItem> holds = new ArrayList<>();
        for (PickerItem item : all) {
            if (item.label().toLowerCase(Locale.ROOT).startsWith(needle)) {
                starts.add(item);
            } else if (item.searchText().contains(needle)) {
                holds.add(item);
            }
        }
        starts.addAll(holds);
        return starts;
    }

    /**
     * Cuts one page out of a list.
     *
     * <p>The page index clamps into range, so a stale token from a list that shrank still
     * shows a valid page instead of an empty one.
     *
     * @param all    every row of the source
     * @param search the search text, or null
     * @param index  the wanted page number, counted from 0
     */
    public static Page page(List<PickerItem> all, String search, int index) {
        List<PickerItem> source = all == null ? List.of() : all;
        List<PickerItem> matched = filter(source, search);
        int pageCount = Math.max(1, (matched.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int safeIndex = Math.max(0, Math.min(index, pageCount - 1));
        int from = safeIndex * PAGE_SIZE;
        int to = Math.min(matched.size(), from + PAGE_SIZE);
        List<PickerItem> rows = from >= matched.size() ? List.of() : List.copyOf(matched.subList(from, to));
        String normalized = search == null || search.isBlank() ? null : search.trim();
        return new Page(rows, safeIndex, pageCount, matched.size(), source.size(), normalized, from);
    }

    /**
     * Builds the panel of one page.
     *
     * <p>The panel holds a heading, the position line, the select menu of the page, and one
     * control row. The row holds Previous, Next, Search, Clear and Back. Discord holds 5
     * children in an action row, and the row never grows past that number, because Clear
     * only appears while a search is active and Back only appears below the landing screen.
     *
     * @param page     the page to show
     * @param title    the heading of the panel
     * @param prompt   the placeholder of the select menu
     * @param selectId the action part of the select id, such as {@link MenuIds#CAPABILITY}
     * @param token    the state token that every control carries
     * @param back     true for a Back button, false for a Close button
     */
    public static ComponentView view(Page page, String title, String prompt,
                                     String selectId, String token, boolean back) {
        return view(page, title, prompt, selectId, token, back, List.of());
    }

    /**
     * Builds the panel of one page, with rows of its own below the control row.
     *
     * @param extra rows that the caller adds under the controls, such as the control that
     *              fills a picker value by hand
     */
    public static ComponentView view(Page page, String title, String prompt, String selectId,
                                     String token, boolean back, List<? extends ContainerChildComponent> extra) {
        return view(page, title, page.isEmpty() ? null : select(page, selectId, token, prompt),
            token, back, extra);
    }

    /**
     * Builds the panel of one page that collects more than one pick.
     *
     * <p>The select of the page shows the picks of that page as chosen. A change replaces
     * the picks of that page and keeps the picks of every other page.
     *
     * @param picked the ids that the user picked so far, on every page
     * @param extra  rows that the caller adds under the controls, such as the Done control
     */
    public static ComponentView manyView(Page page, String title, String prompt, String selectId,
                                         String token, Collection<String> picked,
                                         List<? extends ContainerChildComponent> extra) {
        StringSelectMenu select = null;
        if (!page.isEmpty()) {
            List<String> chosen = page.items().stream().map(PickerItem::id).filter(picked::contains).toList();
            select = select(page, selectId, token, prompt).createCopy()
                .setRequiredRange(0, page.items().size())
                .setDefaultValues(chosen)
                .build();
        }
        return view(page, title, select, token, true, extra);
    }

    private static ComponentView view(Page page, String title, StringSelectMenu select, String token,
                                      boolean back, List<? extends ContainerChildComponent> extra) {
        List<ContainerChildComponent> children = new ArrayList<>();
        children.add(TextDisplay.of("### " + title));
        children.add(TextDisplay.of(page.indicator()));
        children.add(Separator.createDivider(Separator.Spacing.SMALL));
        if (select != null) {
            children.add(ActionRow.of(select));
        }
        children.add(ActionRow.of(controls(page, token, back)));
        if (extra != null) {
            children.addAll(extra);
        }
        return ComponentView.of(Container.of(children).withAccentColor(EmbedFactory.COLOR_NORMAL));
    }

    /** The select menu of one page. */
    public static StringSelectMenu select(Page page, String selectId, String token, String prompt) {
        List<SelectOption> options = new ArrayList<>(page.items().size());
        for (PickerItem item : page.items()) {
            SelectOption option = SelectOption.of(trim(item.label()), item.id());
            if (item.detail() != null) {
                option = option.withDescription(trim(item.detail()));
            }
            options.add(option);
        }
        StringSelectMenu.Builder builder = StringSelectMenu.create(MenuIds.of(selectId, token))
            .addOptions(options)
            .setRequiredRange(1, 1);
        if (prompt != null && !prompt.isBlank()) {
            builder.setPlaceholder(trim(prompt));
        }
        return builder.build();
    }

    /** The control row of one page. */
    public static List<Button> controls(Page page, String token, boolean back) {
        List<Button> buttons = new ArrayList<>(5);
        boolean paged = page.pageCount() > 1;
        if (paged) {
            buttons.add(Button.secondary(MenuIds.of(MenuIds.PREV, token), "Previous")
                .withDisabled(!page.hasPrev()));
            buttons.add(Button.secondary(MenuIds.of(MenuIds.NEXT, token), "Next")
                .withDisabled(!page.hasNext()));
        }
        if (paged || page.searching()) {
            buttons.add(Button.secondary(MenuIds.of(MenuIds.SEARCH, token), "Search"));
        }
        if (page.searching()) {
            buttons.add(Button.secondary(MenuIds.of(MenuIds.CLEAR, token), "Clear search"));
        }
        buttons.add(back
            ? Button.secondary(MenuIds.of(MenuIds.BACK, token), "Back")
            : Button.secondary(MenuIds.of(MenuIds.CLOSE, token), "Close"));
        return buttons;
    }

    /**
     * The modal that takes a search text.
     *
     * <p>The filter runs on the bot over the whole list. Discord therefore never limits
     * what a search reaches.
     */
    public static Modal searchModal(String token, String title, String current) {
        return oneField(MenuIds.SEARCH_MODAL, token, title, "Search text", current);
    }

    /**
     * The modal that takes a picker value by hand.
     *
     * <p>A feed can come back empty, and a GM sometimes holds the id already. This modal
     * fills the same parameter that the select fills, so an empty list is never a dead end.
     */
    public static Modal valueModal(String token, String label, String current) {
        return oneField(MenuIds.TYPE_MODAL, token, label, label, current);
    }

    private static Modal oneField(String action, String token, String title, String label,
                                  String current) {
        String text = trimFieldLabel(label);
        Label field = current == null || current.isBlank()
            ? Modals.field(MenuIds.SEARCH_FIELD, text, TextInputStyle.SHORT, false, 100)
            : Label.of(text, TextInput.create(MenuIds.SEARCH_FIELD, TextInputStyle.SHORT)
                .setRequired(false).setMaxLength(100).setValue(current).build());
        return Modals.modal(MenuIds.of(action, token), trimTitle(title), field);
    }

    private static String trimFieldLabel(String text) {
        String safe = text == null || text.isBlank() ? "Value" : text;
        return safe.length() <= Label.LABEL_MAX_LENGTH
            ? safe : safe.substring(0, Label.LABEL_MAX_LENGTH - 1) + "…";
    }

    /** Cuts a text to {@link #MAX_LABEL_LENGTH} characters, the most that a select option shows. */
    public static String trim(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_LABEL_LENGTH ? text : text.substring(0, MAX_LABEL_LENGTH - 1) + "…";
    }

    private static String trimTitle(String text) {
        String safe = text == null || text.isBlank() ? "Search" : text;
        return safe.length() <= Modal.MAX_TITLE_LENGTH
            ? safe : safe.substring(0, Modal.MAX_TITLE_LENGTH - 1) + "…";
    }
}
