package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;

/**
 * One thing that a user can ask the bot to do.
 *
 * <p>The bot holds two kinds. A {@link CapabilityView} is a relay endpoint that the
 * capability registry built from the OpenAPI document. A {@link LocalAction} is a control of
 * the bot itself, such as Set channels or Next turn, which no relay endpoint stands behind.
 *
 * <p>Both kinds carry the same six fields, thus one search reads both, and a button that a
 * panel shows is also a row that the search can find.
 *
 * <p>{@link #local} tells the two kinds apart at the point of use. A capability opens through
 * the menu engine. A local action runs through the hub that declares it. See
 * {@code HubNavigation.HubLocal}.
 */
public interface MenuAction {

    /** The value that a select option and an autocomplete choice carry. */
    String id();

    /** The text that the user reads. */
    String label();

    /** The hub that lists it. */
    MenuHub hub();

    /** The second level label inside the hub. It can be empty. */
    String group();

    /** How much authority it needs. */
    AccessLevel access();

    /** One line of help. The list shows it under the label. */
    String summary();

    /** The game system that it needs, or null for any system. */
    default String system() {
        return null;
    }

    /** The relay key scope that it needs, or null when none is known. */
    default String scope() {
        return null;
    }

    /** True when the bot runs it itself, and false when it calls the relay. */
    default boolean local() {
        return false;
    }

    /**
     * True when the menu shows this entry to the user.
     *
     * <p>The lists of local actions and the group screen filter with this method. The
     * catalog of relay capabilities applies the same three tests through
     * {@code ReaderFilter}, and the navigator looks each capability up there again before it
     * opens a form. Keep the two rules equal.
     */
    default boolean visibleTo(MenuContext ctx) {
        if (ctx == null) {
            return false;
        }
        return ctx.allows(access()) && ctx.supports(system()) && ctx.hasScope(scope());
    }
}
