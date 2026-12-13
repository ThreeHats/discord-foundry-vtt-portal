package io.github.threehats.portal.menu;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.ParamPlan;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.interaction.BotModalInteraction;
import net.dv8tion.jda.api.components.ModalTopLevelComponent;
import net.dv8tion.jda.api.components.attachmentupload.AttachmentUpload;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns a {@link FormPlan} into Discord modals.
 *
 * <p>A modal holds five components. A plan with more than five modal fields therefore
 * becomes a chain of modals. The user fills step 1, the panel comes back with an Open form
 * button, and the next step opens. {@link MenuState} carries the values of the earlier
 * steps between the modals, so nothing gets lost on the way.
 *
 * <p>A select menu holds 25 options. A choice field above that number cannot open, and
 * {@link #oversizedChoiceFields} names the fields that need a picker instead. The overlay
 * marks such a parameter with {@code "from": "pick"}.
 *
 * <p>A multi select holds its picks as one JSON array of strings, for example
 * {@code ["Scene.a.Token.b","Scene.a.Token.c"]}. The executor sends that array as it is.
 * A picker that collects more than one pick holds the same array. Both always need one
 * pick: an empty list asks the relay to do nothing, and the relay then reports success.
 *
 * <p>A JSON object of numbers shows as one number field for each key. The fields share a
 * group, and an empty field is left out of the object. When the relay demands the object,
 * the user must fill at least one field of the group.
 *
 * <p>A suggested value shows as a select and a text input in one group. The last option of
 * the select is "Other". The executor sends the chosen suggestion, or the typed text when the
 * user chose "Other" or no option. Any text that is not empty is a valid value.
 */
public final class FormBuilder {

    private FormBuilder() {}

    /** The number of fields in one modal. It is the Discord component limit. */
    public static final int FIELDS_PER_STEP = Modals.MAX_COMPONENTS;

    /** The number of options in one select menu. */
    public static final int MAX_CHOICES = Modals.MAX_OPTIONS;

    /** The longest modal title that Discord accepts. */
    public static final int MAX_TITLE_LENGTH = Modal.MAX_TITLE_LENGTH;

    /** The longest field label that Discord accepts. */
    public static final int MAX_LABEL_LENGTH = Label.LABEL_MAX_LENGTH;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Pattern NUMBER = Pattern.compile("[+-]?\\d+(\\.\\d+)?");

    /** How many modals the plan needs. A plan with no modal field needs none. */
    public static int stepCount(FormPlan plan) {
        int fields = plan.modalFields().size();
        return (fields + FIELDS_PER_STEP - 1) / FIELDS_PER_STEP;
    }

    /**
     * How many modal steps hold a required value.
     *
     * <p>The menu runs a capability as soon as it holds every required value. A plan whose
     * remaining fields are all optional therefore needs no more steps, and a quick action
     * with a single pick runs on that pick.
     *
     * <p>The count is a step count, not a field count. A required field in the second step
     * makes both steps necessary, because the first step holds the fields before it.
     */
    public static int requiredStepCount(FormPlan plan) {
        List<ParamField> fields = plan.modalFields();
        int lastRequired = -1;
        for (int i = 0; i < fields.size(); i++) {
            if (fields.get(i).required() || fields.get(i).groupRequired()) {
                lastRequired = i;
            }
        }
        return lastRequired < 0 ? 0 : (lastRequired / FIELDS_PER_STEP) + 1;
    }

    /** The fields of one modal step, in form order. An out of range step gives an empty list. */
    public static List<ParamField> fieldsOf(FormPlan plan, int step) {
        List<ParamField> fields = plan.modalFields();
        int from = step * FIELDS_PER_STEP;
        if (step < 0 || from >= fields.size()) {
            return List.of();
        }
        return List.copyOf(fields.subList(from, Math.min(fields.size(), from + FIELDS_PER_STEP)));
    }

    /**
     * Builds the modal of one step.
     *
     * <p>Every value that the state already holds comes back as the start value of its
     * field. The user therefore does not type a value twice after a step back.
     *
     * @param plan      the inputs of the capability
     * @param step      the step number, counted from 0
     * @param customId  the modal id, which carries the state token
     * @param collected the values that the menu already holds
     * @throws IllegalArgumentException if the step holds no field, or if a choice or multi
     *         select field holds more than {@value #MAX_CHOICES} options
     */
    public static Modal build(FormPlan plan, int step, String customId, Map<String, String> collected) {
        List<ParamField> fields = fieldsOf(plan, step);
        if (fields.isEmpty()) {
            throw new IllegalArgumentException(
                "Plan " + plan.capabilityId() + " has no modal step " + step + ".");
        }
        List<ParamField> oversized = oversizedChoiceFields(plan);
        if (!oversized.isEmpty()) {
            throw new IllegalArgumentException(
                "Plan " + plan.capabilityId() + " has a choice field above " + MAX_CHOICES
                    + " options: " + names(oversized) + ". Mark it as a picker parameter.");
        }
        Map<String, String> values = collected == null ? Map.of() : collected;
        ModalTopLevelComponent[] components = new ModalTopLevelComponent[fields.size()];
        for (int i = 0; i < fields.size(); i++) {
            components[i] = label(fields.get(i), values.get(fields.get(i).name()));
        }
        return Modals.modal(customId, title(plan, step), components);
    }

    /** The title of one modal step. A plan of more than one step names the position. */
    public static String title(FormPlan plan, int step) {
        int steps = stepCount(plan);
        String base = plan.title();
        String suffix = steps > 1 ? " (" + (step + 1) + " of " + steps + ")" : "";
        int room = MAX_TITLE_LENGTH - suffix.length();
        if (base.length() > room) {
            base = base.substring(0, Math.max(1, room - 1)) + "…";
        }
        return base + suffix;
    }

    /**
     * Reads back the answers of one step.
     *
     * <p>The map holds only the fields of that step, and only the ones that the user
     * answered. Merge it into the state with {@link MenuState#withParams}.
     */
    public static Map<String, String> read(FormPlan plan, int step, BotModalInteraction event) {
        Map<String, String> out = new LinkedHashMap<>();
        for (ParamField field : fieldsOf(plan, step)) {
            if (field.kind() == FieldKind.MULTI) {
                List<String> picked = event.getValues(field.name());
                if (!picked.isEmpty()) {
                    out.put(field.name(), array(picked));
                }
                continue;
            }
            if (field.kind() == FieldKind.ATTACHMENT) {
                List<AttachmentInput.Attachment> files = event.getAttachments(field.name());
                if (!files.isEmpty()) {
                    out.put(field.name(), files.get(0).toJson());
                }
                continue;
            }
            String value = event.getValue(field.name());
            if (value == null) {
                continue;
            }
            String trimmed = value.trim();
            if (!trimmed.isEmpty()) {
                out.put(field.name(), trimmed);
            }
        }
        return out;
    }

    /**
     * Checks the collected values against the plan.
     *
     * <p>The result is empty when the capability can run. Each entry is one sentence for
     * the user.
     */
    public static List<String> validate(FormPlan plan, Map<String, String> collected) {
        Map<String, String> values = collected == null ? Map.of() : collected;
        List<String> problems = new ArrayList<>();
        for (ParamField field : plan.fields()) {
            String value = values.get(field.name());
            boolean absent = value == null || value.isBlank()
                || (field.kind().takesList() && picked(value).isEmpty());
            if ((field.required() || field.kind().takesList()) && absent) {
                problems.add(field.label() + " is a required value.");
                continue;
            }
            if (absent) {
                continue;
            }
            if (field.kind() == FieldKind.NUMBER && !NUMBER.matcher(value.trim()).matches()) {
                problems.add(field.label() + " needs a number. " + Texts.gave(value));
            } else if (field.kind() == FieldKind.NUMBER) {
                double number = Double.parseDouble(value.trim());
                if (field.min() != null && number < field.min()) {
                    problems.add(field.label() + " must be " + bound(field.min()) + " or more.");
                }
                if (field.max() != null && number > field.max()) {
                    problems.add(field.label() + " must be " + bound(field.max()) + " or less.");
                }
            }
            if ((field.kind() == FieldKind.CHOICE || field.kind() == FieldKind.SUGGEST)
                && !holds(field, value)) {
                problems.add(field.label() + " does not accept `" + value + "`.");
            }
            if (field.kind() == FieldKind.BOOL && preset(value.trim()) == null) {
                problems.add(field.label() + " needs Yes or No.");
            }
            if (field.kind() == FieldKind.ATTACHMENT && AttachmentInput.Attachment.fromJson(value) == null) {
                problems.add(field.label() + " needs a file from the form.");
            }
            if (field.kind() == FieldKind.MULTI) {
                for (String one : picked(value)) {
                    if (!holds(field, one)) {
                        problems.add(field.label() + " does not accept `" + one + "`.");
                    }
                }
            }
        }
        problems.addAll(emptyGroups(plan, values));
        return problems;
    }

    /** One sentence for each required group whose fields are all empty. */
    private static List<String> emptyGroups(FormPlan plan, Map<String, String> values) {
        Map<String, List<String>> empty = new LinkedHashMap<>();
        Set<String> filled = new HashSet<>();
        for (ParamField field : plan.fields()) {
            if (field.group() == null || !field.groupRequired()) {
                continue;
            }
            String value = values.get(field.name());
            boolean other = field.kind() == FieldKind.SUGGEST && ParamPlan.OTHER_CHOICE.equals(value);
            if (value == null || value.isBlank() || other) {
                empty.computeIfAbsent(field.group(), g -> new ArrayList<>()).add(field.label());
            } else {
                filled.add(field.group());
            }
        }
        List<String> out = new ArrayList<>();
        empty.forEach((group, labels) -> {
            if (!filled.contains(group)) {
                out.add("Give a value in at least one of these fields: " + String.join(", ", labels) + ".");
            }
        });
        return out;
    }

    private static String bound(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    /** True when the capability can run with the collected values. A test reads this. */
    public static boolean complete(FormPlan plan, Map<String, String> collected) {
        return validate(plan, collected).isEmpty();
    }

    /** The picks of a multi select as one JSON array, which is the value the state holds. */
    static String array(List<String> picked) {
        try {
            return MAPPER.writeValueAsString(picked);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A list of strings did not turn into JSON.", e);
        }
    }

    /**
     * The picks that a multi select value holds.
     *
     * <p>A value that is not a JSON array of strings gives an empty list.
     */
    public static List<String> picked(String value) {
        if (value == null || !value.trim().startsWith("[")) {
            return List.of();
        }
        try {
            JsonNode node = MAPPER.readTree(value);
            List<String> out = new ArrayList<>();
            for (JsonNode item : node) {
                if (!item.isTextual()) {
                    return List.of();
                }
                out.add(item.asText());
            }
            return List.copyOf(out);
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    /**
     * The choice fields that hold more than {@value #MAX_CHOICES} options.
     *
     * <p>Such a field cannot open in a modal. The overlay marks it as a picker parameter
     * instead. The drift test of the registry uses this method to catch the mistake before
     * a user meets it.
     */
    public static List<ParamField> oversizedChoiceFields(FormPlan plan) {
        return plan.fields().stream()
            .filter(f -> (f.kind() == FieldKind.CHOICE || f.kind() == FieldKind.MULTI
                || f.kind() == FieldKind.SUGGEST)
                && f.choices().size() > MAX_CHOICES)
            .toList();
    }

    private static Label label(ParamField field, String value) {
        String text = trimLabel(field.label());
        return switch (field.kind()) {
            case BOOL -> Modals.bool(field.name(), text, field.required(), preset(value));
            case CHOICE, SUGGEST -> withDefault(
                Modals.select(field.name(), text, field.choices(), field.required()), field, value);
            case MULTI -> withDefaults(
                Modals.multiSelect(field.name(), text, field.choices(), 1, MAX_CHOICES), field, value);
            case NUMBER -> textInput(field, text, TextInputStyle.SHORT, value);
            // Discord cannot give a file field a start value, thus a step back asks again.
            case ATTACHMENT -> Label.of(text, AttachmentUpload.create(field.name())
                .setRequiredRange(1, 1)
                .setRequired(field.required())
                .build());
            default -> textInput(field, text, TextInputStyle.SHORT, value);
        };
    }

    /**
     * Builds a text input with a start value.
     *
     * <p>{@code Modals.field} covers the empty case. It carries no start value, so the
     * step back path builds the input here instead.
     */
    private static Label textInput(ParamField field, String text, TextInputStyle style, String value) {
        if (value == null || value.isBlank()) {
            return Modals.field(field.name(), text, style, field.required());
        }
        return Label.of(text, TextInput.create(field.name(), style)
            .setRequired(field.required())
            .setValue(value)
            .build());
    }

    /** Marks the stored option of a select as chosen. An unknown value changes nothing. */
    private static Label withDefault(Label label, ParamField field, String value) {
        if (value == null || !holds(field, value)) {
            return label;
        }
        if (label.getChild() instanceof StringSelectMenu menu) {
            return label.withChild(menu.createCopy().setDefaultValues(value).build());
        }
        return label;
    }

    /** Marks the stored picks of a multi select as chosen. A value the list lacks is left out. */
    private static Label withDefaults(Label label, ParamField field, String value) {
        List<String> picked = picked(value).stream().filter(v -> holds(field, v)).toList();
        if (picked.isEmpty()) {
            return label;
        }
        if (label.getChild() instanceof StringSelectMenu menu) {
            return label.withChild(menu.createCopy().setDefaultValues(picked).build());
        }
        return label;
    }

    private static boolean holds(ParamField field, String value) {
        for (Modals.Choice choice : field.choices()) {
            if (choice.value().equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static Boolean preset(String value) {
        if (value == null) {
            return null;
        }
        return Modals.TRUE.equalsIgnoreCase(value) ? Boolean.TRUE
            : Modals.FALSE.equalsIgnoreCase(value) ? Boolean.FALSE : null;
    }

    private static String trimLabel(String text) {
        if (text == null || text.isBlank()) {
            return "Value";
        }
        return text.length() <= MAX_LABEL_LENGTH
            ? text : text.substring(0, MAX_LABEL_LENGTH - 1) + "…";
    }

    private static String names(List<ParamField> fields) {
        return String.join(", ", fields.stream().map(ParamField::name).toList());
    }
}
