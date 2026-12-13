package io.github.threehats.portal.menu;

import java.util.Optional;

/**
 * The eight hub commands, and the single character that stands for each one inside a menu
 * token.
 *
 * <p>The character travels in the token of every component id that the menu builds. A
 * reader gets it back without the state cache. Therefore a panel that outlives its cached
 * state still names its own hub, and the menu opens again at the correct landing screen
 * instead of a dead end. See {@link MenuStateCache#recover}.
 */
public enum MenuHub {

    SHEET('s', "sheet", "Character sheet"),
    ENCOUNTER('e', "encounter", "Encounter"),
    PARTY('p', "party", "Party"),
    WORLD('w', "world", "World"),
    CHAT('h', "chat", "Chat"),
    SETTINGS('g', "settings", "Settings"),
    ROLL('r', "roll", "Roll"),
    HELP('x', "help", "Help");

    private final char code;
    private final String id;
    private final String title;

    MenuHub(char code, String id, String title) {
        this.code = code;
        this.id = id;
        this.title = title;
    }

    /** The character that the token carries. */
    public char code() {
        return code;
    }

    /** The overlay name of the hub, and the slash command name. */
    public String id() {
        return id;
    }

    /** The heading that the landing panel shows. */
    public String title() {
        return title;
    }

    /** The slash command that opens this hub, with the leading slash. */
    public String command() {
        return "/" + id;
    }

    /** Finds a hub by its overlay name. The match ignores case. */
    public static Optional<MenuHub> byId(String id) {
        if (id == null) {
            return Optional.empty();
        }
        for (MenuHub hub : values()) {
            if (hub.id.equalsIgnoreCase(id)) {
                return Optional.of(hub);
            }
        }
        return Optional.empty();
    }

    /** Finds a hub by the character that a token carries. */
    public static Optional<MenuHub> byCode(char code) {
        for (MenuHub hub : values()) {
            if (hub.code == code) {
                return Optional.of(hub);
            }
        }
        return Optional.empty();
    }
}
