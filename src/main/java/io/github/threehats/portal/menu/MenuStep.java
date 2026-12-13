package io.github.threehats.portal.menu;

/**
 * The screen that a {@link MenuState} shows.
 *
 * <p>The four steps make one drill down. The hub landing lists the groups. A group lists
 * the capabilities. A capability collects its inputs. A picker step sits between the last
 * two when one input is an entity that the user browses.
 */
public enum MenuStep {

    /** The landing screen of a hub. It lists the groups. */
    HUB('h'),

    /** The capability list of one group. */
    CAPABILITY('c'),

    /** A paged entity picker that fills one parameter. */
    PICK('p'),

    /** The form screen of one capability. It opens the modal and runs the call. */
    FORM('f');

    private final char code;

    MenuStep(char code) {
        this.code = code;
    }

    /** The character that the token carries. */
    public char code() {
        return code;
    }

    /** Finds a step by the character that a token carries, or gives {@link #HUB}. */
    public static MenuStep byCode(char code) {
        for (MenuStep step : values()) {
            if (step.code == code) {
                return step;
            }
        }
        return HUB;
    }
}
