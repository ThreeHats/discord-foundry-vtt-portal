package io.github.threehats.portal.menu;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Where one user stands in a menu, and what the menu already collected.
 *
 * <p>Discord holds a component id at 100 characters. A token derived actor uuid alone
 * reaches about 85 characters with the prefixes that the bot uses today. Therefore this
 * state never travels inline. It goes to {@link MenuStateCache}, which gives back a short
 * token, and the token travels in the component id.
 *
 * <p>The record does not change. Each {@code with} method gives a new record. The state
 * carries the token of its parent screen, so a Back button walks the chain up without a
 * second store.
 *
 * @param step         the screen that the state shows
 * @param hub          the hub that the user opened
 * @param group        the chosen group, or null before the user chooses one
 * @param capabilityId the chosen capability, or null before the user chooses one
 * @param params       the values that the menu collected, keyed by wire name
 * @param page         the page index of a list screen, counted from 0
 * @param search       the picker search text, or null when no search is active
 * @param formStep     the modal step, counted from 0. A plan with more than five modal
 *                     fields needs more than one step
 * @param pick         the parameter that the picker screen fills, or null
 * @param backToken    the token of the parent screen, or null at the landing screen
 * @param followUp     true when the state belongs to a follow-up button of an answer. Only
 *                     such a state runs at once, without the form. Each with* copy clears
 *                     it
 */
public record MenuState(
        MenuStep step,
        MenuHub hub,
        String group,
        String capabilityId,
        Map<String, String> params,
        int page,
        String search,
        int formStep,
        String pick,
        String backToken,
        boolean followUp) {

    public MenuState(MenuStep step, MenuHub hub, String group, String capabilityId,
                     Map<String, String> params, int page, String search, int formStep, String pick,
                     String backToken) {
        this(step, hub, group, capabilityId, params, page, search, formStep, pick, backToken, false);
    }

    public MenuState {
        Objects.requireNonNull(hub, "hub");
        step = step == null ? MenuStep.HUB : step;
        params = params == null ? Map.of() : orderedCopy(params);
        page = Math.max(0, page);
        formStep = Math.max(0, formStep);
        group = blankToNull(group);
        capabilityId = blankToNull(capabilityId);
        search = blankToNull(search);
        pick = blankToNull(pick);
        backToken = blankToNull(backToken);
    }

    /** The landing screen of a hub. It has no parent, so it shows a Close control. */
    public static MenuState landing(MenuHub hub) {
        return new MenuState(MenuStep.HUB, hub, null, null, Map.of(), 0, null, 0, null, null);
    }

    /** The capability list of one group. The parent is the landing screen. */
    public MenuState toGroup(String group, String backToken) {
        return new MenuState(MenuStep.CAPABILITY, hub, group, null, Map.of(), 0, null, 0, null, backToken);
    }

    /** The form screen of one capability. The parent is the capability list. */
    public MenuState toCapability(String capabilityId, String backToken) {
        return new MenuState(MenuStep.FORM, hub, group, capabilityId, Map.of(), 0, null, 0, null, backToken);
    }

    /**
     * The picker screen that fills one parameter.
     *
     * @param backToken the token of the screen that Back shows. It is the form screen when the
     *                  user opens the picker from the form. When the menu opens the picker
     *                  before the form, it is the parent of the form for the first picker and
     *                  the picker before it for each later one. It is null for a picker of a
     *                  hub control
     */
    public MenuState toPick(String parameter, String backToken) {
        return new MenuState(MenuStep.PICK, hub, group, capabilityId, params, 0, null, formStep,
                parameter, backToken);
    }

    /** Goes back to the form screen and keeps every collected value. */
    public MenuState toForm() {
        return new MenuState(MenuStep.FORM, hub, group, capabilityId, params, 0, null, formStep,
                null, backToken);
    }

    /** A copy with another parent screen. */
    public MenuState withBack(String backToken) {
        return new MenuState(step, hub, group, capabilityId, params, page, search, formStep, pick, backToken,
                followUp);
    }

    /** A copy on another page of the same list. */
    public MenuState withPage(int page) {
        return new MenuState(step, hub, group, capabilityId, params, page, search, formStep, pick, backToken);
    }

    /** A copy with another search text. The caller resets the page. */
    public MenuState withSearch(String search) {
        return new MenuState(step, hub, group, capabilityId, params, page, search, formStep, pick, backToken);
    }

    /** A copy that carries one more collected value. A null value removes the entry. */
    public MenuState withParam(String name, String value) {
        Map<String, String> next = new LinkedHashMap<>(params);
        if (value == null) {
            next.remove(name);
        } else {
            next.put(name, value);
        }
        return new MenuState(step, hub, group, capabilityId, next, page, search, formStep, pick, backToken);
    }

    /** A copy that carries every given value on top of the collected ones. */
    public MenuState withParams(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(params);
        values.forEach((k, v) -> {
            if (v == null) {
                next.remove(k);
            } else {
                next.put(k, v);
            }
        });
        return new MenuState(step, hub, group, capabilityId, next, page, search, formStep, pick, backToken);
    }

    /** A copy on another modal step. */
    public MenuState withFormStep(int formStep) {
        return new MenuState(step, hub, group, capabilityId, params, page, search, formStep, pick, backToken);
    }

    /** A copy that a follow-up button of an answer may run. */
    public MenuState asFollowUp() {
        return new MenuState(step, hub, group, capabilityId, params, page, search, formStep, pick, backToken,
                true);
    }

    /** True when a Back control has a target. */
    public boolean hasBack() {
        return backToken != null;
    }

    /** One collected value, or null. */
    public String param(String name) {
        return params.get(name);
    }

    /** A copy that keeps the order of the form and leaves out a null name or a null value. */
    private static Map<String, String> orderedCopy(Map<String, String> params) {
        Map<String, String> copy = new LinkedHashMap<>();
        params.forEach((k, v) -> {
            if (k != null && v != null) {
                copy.put(k, v);
            }
        });
        return Collections.unmodifiableMap(copy);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
