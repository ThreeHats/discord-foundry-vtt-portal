package io.github.threehats.portal.menu;

/**
 * The component ids of the menu, and the rule that keeps every one of them short.
 *
 * <p>An id is {@code menu:<action>:<token>}. The action names the control. The token is a
 * {@link MenuStateCache} handle of {@link MenuStateCache#TOKEN_LENGTH} characters. An id
 * from {@link #withTail} also carries a short value after the token. Discord holds 100
 * characters, and {@link #of} refuses a longer id.
 */
public final class MenuIds {

    private MenuIds() {}

    /** The first segment of every menu component id. */
    public static final String NAMESPACE = "menu";

    /** The longest id that Discord accepts. */
    public static final int MAX_LENGTH = 100;

    /** The group select of a landing screen. */
    public static final String GROUP = "menu:grp";

    /** The capability select of a group screen. */
    public static final String CAPABILITY = "menu:cap";

    /** The entity select of a picker screen. */
    public static final String PICK = "menu:pick";

    /** The select of a picker screen that collects more than one entity. */
    public static final String PICK_SOME = "menu:picks";

    /** The button that ends a picker screen that collects more than one entity. */
    public static final String DONE = "menu:done";

    /** The previous page button of any list screen. */
    public static final String PREV = "menu:prev";

    /** The next page button of any list screen. */
    public static final String NEXT = "menu:next";

    /** The button that opens the search modal. */
    public static final String SEARCH = "menu:find";

    /** The button that drops the search text. */
    public static final String CLEAR = "menu:clr";

    /** The button that goes one screen up. */
    public static final String BACK = "menu:back";

    /** The button that closes a landing screen. */
    public static final String CLOSE = "menu:close";

    /** The button that opens the form modal of the current step. */
    public static final String OPEN = "menu:open";

    /** The button that opens the form modal again at the first step. */
    public static final String EDIT = "menu:edit";

    /** The select that names which picker parameter to fill. */
    public static final String CHOOSE = "menu:chz";

    /**
     * A landing screen button that opens one capability.
     *
     * <p>This id carries a tail: {@code menu:qa:<token>:<operationId>}. Every other id ends
     * at the token. The button therefore names the action it draws, and a list that changes
     * between the draw and the click can never move a button onto another action. See
     * {@link #withTail} and {@link #tail}.
     */
    public static final String QUICK = "menu:qa";

    /** The button that fills a picker value by hand, when the list holds nothing useful. */
    public static final String TYPE = "menu:type";

    /** The id of the modal that {@link #TYPE} opens. */
    public static final String TYPE_MODAL = "menu:tval";

    /** The button that runs the capability. */
    public static final String RUN = "menu:run";

    /** The id of a form modal that a panel opened. The answer edits that panel. */
    public static final String FORM_MODAL = "menu:form";

    /**
     * The id of a form modal that a slash command opened.
     *
     * <p>Discord accepts an edit answer only for a modal that a component opened. A modal
     * that {@code /do} opens has no panel behind it, so its answer is a new private message.
     * The two ids therefore stay apart, and the handler reads which one it holds.
     */
    public static final String COMMAND_FORM_MODAL = "menu:cform";

    /**
     * The buttons that page a list answer.
     *
     * <p>These are not {@link #PREV} and {@link #NEXT}. Those page a menu or a picker, which
     * is a screen the engine draws from its own state. A list answer is the result of a
     * capability that already ran, thus its buttons carry the wanted page in the tail and the
     * handler runs the capability again for that page.
     */
    public static final String RESULT_PAGE = "menu:rpage";

    /**
     * The button on an answer that runs a second capability with one value of that answer.
     *
     * <p>The token holds a stored state with the second capability and the value, thus the
     * value never travels in the id. See {@code CapabilityOverlay.FollowUp}.
     */
    public static final String FOLLOW_UP = "menu:fup";

    /** The id of the search modal. */
    public static final String SEARCH_MODAL = "menu:srch";

    /** The single field of the search modal. */
    public static final String SEARCH_FIELD = "q";

    /**
     * True when this control can answer with a modal.
     *
     * <p>A modal must be the first answer to an interaction, thus a handler must not defer
     * before it opens one. Every other control should defer first, because the screen behind
     * it reads lists from the relay and Discord gives an interaction three seconds.
     *
     * <p>The list is the set of actions that {@code Navigator.handle} can answer with
     * {@code Kind.MODAL}. Keep the two together.
     */
    public static boolean mayOpenModal(String customId) {
        String action = action(customId);
        return TYPE.equals(action)
                || CAPABILITY.equals(action)
                || SEARCH.equals(action)
                || OPEN.equals(action)
                || EDIT.equals(action)
                || QUICK.equals(action);
    }

    /**
     * Builds one component id.
     *
     * @throws IllegalArgumentException if the id grows past {@value #MAX_LENGTH} characters
     */
    public static String of(String action, String token) {
        String id = action + ":" + token;
        if (id.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                "Component id " + id + " is " + id.length() + " characters. Discord holds "
                    + MAX_LENGTH + ".");
        }
        return id;
    }

    /**
     * Builds one component id that carries a value after the token.
     *
     * <p>A state token never holds a colon, so the tail stays readable. A quick action button
     * has the longest id, and a test proves that each one in the overlay fits.
     *
     * @throws IllegalArgumentException if the id grows past {@value #MAX_LENGTH} characters
     */
    public static String withTail(String action, String token, String tail) {
        return of(action, token + ":" + tail);
    }

    /** True when {@link #withTail} can build the id inside {@value #MAX_LENGTH} characters. */
    public static boolean fitsWithTail(String action, String token, String tail) {
        return action.length() + 1 + token.length() + 1 + tail.length() <= MAX_LENGTH;
    }

    /** The part after the token, or null when the id carries none. */
    public static String tail(String customId) {
        String token = rawToken(customId);
        if (token == null) {
            return null;
        }
        int colon = token.indexOf(':');
        return colon < 0 ? null : token.substring(colon + 1);
    }

    /** True when the id belongs to the menu. */
    public static boolean isMenu(String customId) {
        return customId != null && customId.startsWith(NAMESPACE + ":");
    }

    /** The {@code menu:<action>} part of an id, or null when the id is not a menu id. */
    public static String action(String customId) {
        if (!isMenu(customId)) {
            return null;
        }
        int second = customId.indexOf(':', NAMESPACE.length() + 1);
        return second < 0 ? customId : customId.substring(0, second);
    }

    /** True when the action names a form modal, whatever opened it. */
    public static boolean isFormModal(String action) {
        return FORM_MODAL.equals(action) || COMMAND_FORM_MODAL.equals(action);
    }

    /** True when a slash command opened the modal, so the answer is a new message. */
    public static boolean isCommandModal(String customId) {
        return COMMAND_FORM_MODAL.equals(action(customId));
    }

    /**
     * The token part of an id, or null when the id carries none.
     *
     * <p>The token stops at the next colon, so an id with a tail gives the token alone. See
     * {@link #withTail}.
     */
    public static String token(String customId) {
        String raw = rawToken(customId);
        if (raw == null) {
            return null;
        }
        int colon = raw.indexOf(':');
        return colon < 0 ? raw : raw.substring(0, colon);
    }

    /** Everything after the {@code menu:<action>:} prefix, the tail included. */
    private static String rawToken(String customId) {
        if (!isMenu(customId)) {
            return null;
        }
        int second = customId.indexOf(':', NAMESPACE.length() + 1);
        return second < 0 ? null : customId.substring(second + 1);
    }
}
