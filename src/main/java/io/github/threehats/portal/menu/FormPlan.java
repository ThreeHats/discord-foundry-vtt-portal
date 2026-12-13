package io.github.threehats.portal.menu;

import java.util.List;
import java.util.Objects;

/**
 * Every input that one capability needs from the user, in form order.
 *
 * <p>{@link FormBuilder} turns the plan into one modal, or into a chain of modals when the
 * plan holds more than five modal fields. The picker fields run before the first modal.
 *
 * @param capabilityId the capability that the plan belongs to
 * @param title        the modal title. Discord holds 45 characters, and the form builder
 *                     cuts a longer one
 * @param fields       the inputs, in the order that the form shows
 */
public record FormPlan(String capabilityId, String title, List<ParamField> fields) {

    public FormPlan {
        Objects.requireNonNull(capabilityId, "capabilityId");
        fields = fields == null ? List.of() : List.copyOf(fields);
        title = title == null || title.isBlank() ? capabilityId : title;
    }

    /** An empty plan, for a capability that needs no input. */
    public static FormPlan empty(String capabilityId, String title) {
        return new FormPlan(capabilityId, title, List.of());
    }

    /** The fields that a modal collects, in order. */
    public List<ParamField> modalFields() {
        return fields.stream().filter(ParamField::inModal).toList();
    }

    /** The fields that a picker collects, in order. They run before the first modal. */
    public List<ParamField> pickFields() {
        return fields.stream().filter(f -> !f.inModal()).toList();
    }

    /** One field by wire name, or null. */
    public ParamField field(String name) {
        for (ParamField f : fields) {
            if (f.name().equals(name)) {
                return f;
            }
        }
        return null;
    }

    /** True when the plan asks the user for nothing. */
    public boolean isEmpty() {
        return fields.isEmpty();
    }
}
