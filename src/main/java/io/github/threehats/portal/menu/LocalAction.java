package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;

import java.util.List;
import java.util.Objects;

/**
 * One control of the bot itself, as the menu shows it.
 *
 * <p>A hub such as {@code /settings} or {@code /encounter} draws buttons and select rows that no
 * relay endpoint stands behind: Set channels, Connect to relay, Next turn, Send. The
 * capability registry cannot hold them, because it comes from the OpenAPI document of the
 * relay. A hub declares them here instead, and the hub then builds its own panel from the
 * same declaration. One list therefore feeds the panel, {@code /do} and the {@code action}
 * option of the hub command.
 *
 * <p>The id travels as a select option value and as an autocomplete value, exactly as a
 * capability id does. It must not collide with an {@code operationId}, so every id carries
 * the name of its hub and a colon, for example {@code settings:channels}. An operationId
 * holds no colon, thus the two spaces cannot meet.
 *
 * @param id      the namespaced id, for example {@code encounter:next}. The hub reuses the id
 *                of its own component where it can, which keeps the routing simple
 * @param hub     the hub that lists it
 * @param group   the second level menu label inside the hub
 * @param label   the text that the user reads
 * @param access  how much authority it needs. The handler tests this again
 * @param summary one line of help
 * @param system  the game system that it needs, or null for any system
 * @param scope   the relay key scope that it needs, or null when it needs none
 * @param moreScopes the other relay key scopes that it needs. A control that sends two
 *                calls, such as an upload and then a create, needs the scope of each
 */
public record LocalAction(
        String id,
        MenuHub hub,
        String group,
        String label,
        AccessLevel access,
        String summary,
        String system,
        String scope,
        List<String> moreScopes) implements MenuAction {

    /** A control that works on every game system and needs no relay key scope. */
    public LocalAction(String id, MenuHub hub, String group, String label, AccessLevel access, String summary) {
        this(id, hub, group, label, access, summary, null, null);
    }

    /** A control that needs one relay key scope at most. */
    public LocalAction(String id, MenuHub hub, String group, String label, AccessLevel access, String summary,
                       String system, String scope) {
        this(id, hub, group, label, access, summary, system, scope, List.of());
    }

    public LocalAction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(hub, "hub");
        if (id.isBlank()) {
            throw new IllegalArgumentException("A local action needs an id.");
        }
        if (id.indexOf(':') < 0) {
            throw new IllegalArgumentException(
                "Local action id " + id + " holds no colon. An id without one can collide with "
                    + "an OpenAPI operationId. Write the hub name first, as in settings:channels.");
        }
        if (id.length() > CapabilityView.MAX_ID_LENGTH) {
            throw new IllegalArgumentException(
                "Local action id " + id + " is " + id.length()
                    + " characters. A select option value holds " + CapabilityView.MAX_ID_LENGTH + ".");
        }
        label = label == null || label.isBlank() ? id : label;
        group = group == null ? "" : group;
        access = access == null ? AccessLevel.GM : access;
        summary = summary == null ? "" : summary;
        system = system == null || system.isBlank() ? null : system;
        scope = scope == null || scope.isBlank() ? null : scope;
        moreScopes = moreScopes == null ? List.of() : List.copyOf(moreScopes);
    }

    @Override
    public boolean visibleTo(MenuContext ctx) {
        return MenuAction.super.visibleTo(ctx) && moreScopes.stream().allMatch(ctx::hasScope);
    }

    @Override
    public boolean local() {
        return true;
    }
}
