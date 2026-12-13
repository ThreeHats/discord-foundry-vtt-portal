package io.github.threehats.portal.capability;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * What the user interface must collect before a capability can run.
 *
 * <p>The plan reads the generated {@link Capability} and its overlay entry, and
 * it sorts every input into one of four buckets. Context values need no
 * question. Picker steps run first, because the answer of a picker is a value
 * the form cannot type. Form fields go into a modal. Unsupported inputs are the
 * ones the engine cannot collect yet, and they are named rather than dropped.
 *
 * <p>This record is the contract between the engine and the user interface. It
 * holds data only. No JDA type appears here, so a test can read a plan without
 * a Discord connection.
 *
 * @param capabilityId the {@code operationId} the plan describes
 * @param context      values the bot fills, in document order
 * @param pickers      picker steps to run before the form, in document order
 * @param fields       modal fields, required ones first, then optional ones
 * @param unsupported  inputs the engine cannot collect, each with a reason
 */
public record ParamPlan(
        String capabilityId,
        List<ContextParam> context,
        List<PickerStep> pickers,
        List<FormField> fields,
        List<UnsupportedParam> unsupported) {

    /**
     * The number of fields one modal holds.
     *
     * <p>This is the Discord limit that JDA publishes as
     * {@code net.dv8tion.jda.api.modals.Modal.MAX_COMPONENTS}. The constant is
     * repeated here to keep this record free of JDA types.
     * {@code ParamPlanTest} asserts that the two agree.
     */
    public static final int MAX_MODAL_FIELDS = 5;

    /** The query key the relay client adds from the guild configuration. */
    public static final String CLIENT_ID = "clientId";

    /**
     * The claim that lowers the authority of a call.
     *
     * <p>{@code CapabilityExecutor} attaches this to every call from the link of
     * the invoking user. No form asks for it. See {@code docs/OVERLAY-SCHEMA.md}.
     */
    public static final String USER_ID = "userId";

    /**
     * The field name that carries one key of an {@link ParamSource#OBJECT} parameter.
     *
     * <p>A key holds no dot, thus the name cannot match another parameter or another key.
     */
    public static String objectField(String object, String key) {
        return object + "." + key;
    }

    /**
     * The field name that carries one entry of a {@link ParamSource#LIST} parameter.
     *
     * @param index the position of the entry, counted from 1
     */
    public static String listField(String list, int index) {
        return list + "." + index;
    }

    /**
     * The field name of the text input that goes with a {@link ParamSource#SUGGEST} select.
     *
     * <p>A wire name holds no dot, thus the name cannot match another parameter.
     */
    public static String otherField(String param) {
        return param + ".other";
    }

    /**
     * The field name of the file field that goes with an {@link ParamSource#IMAGE} text input.
     *
     * <p>A wire name holds no dot, thus the name cannot match another parameter.
     */
    public static String fileField(String param) {
        return param + ".file";
    }

    /** The label of the file field of an {@link ParamSource#IMAGE} parameter. */
    public static final String IMAGE_FILE_LABEL = "Image file";

    /**
     * The option value of the "Other" choice of a {@link ParamSource#SUGGEST} select. The user
     * then types the value in the text input of the same parameter.
     */
    public static final String OTHER_CHOICE = "~other";

    /** The inputs the transport supplies, which no plan collects. */
    public static final Set<String> TRANSPORT_PARAMS = Set.of(CLIENT_ID, USER_ID);

    public ParamPlan {
        Objects.requireNonNull(capabilityId, "capabilityId");
        context = context == null ? List.of() : List.copyOf(context);
        pickers = pickers == null ? List.of() : List.copyOf(pickers);
        fields = fields == null ? List.of() : List.copyOf(fields);
        unsupported = unsupported == null ? List.of() : List.copyOf(unsupported);
    }

    // ------------------------------------------------------------------ parts

    /**
     * One value the bot fills without a question.
     *
     * @param name     the wire name
     * @param from     {@link ParamSource#ACTIVE_ACTOR}, {@link ParamSource#USER}
     *                 or {@link ParamSource#CONST}
     * @param value    the fixed text, for a const, otherwise null
     * @param required true when the relay rejects the call without the value
     */
    public record ContextParam(String name, ParamSource from, String value, boolean required) {
    }

    /**
     * One list the user browses before the form opens.
     *
     * @param name     the wire name that takes the picked value
     * @param label    the text the user reads
     * @param source   the named picker feed, such as {@code world.scenes}
     * @param required true when the relay rejects the call without the value, or when the
     *                 overlay does not mark the pick optional
     */
    public record PickerStep(String name, String label, String source, boolean required) {
    }

    /**
     * One modal component.
     *
     * @param name        the wire name that takes the answer, and the component id
     * @param label       the text the user reads
     * @param kind        which component collects the answer
     * @param type        the JSON type the relay expects
     * @param required    true when the relay rejects the call without a value
     * @param choices     the named choice list, for {@link FieldKind#CHOICE}
     * @param source      the named picker feed that fills the options, for {@link FieldKind#MULTI}
     * @param description the summary from the OpenAPI document, or an empty string
     * @param object      the wire name of the {@link ParamSource#OBJECT}, {@link ParamSource#LIST},
     *                    {@link ParamSource#SUGGEST} or {@link ParamSource#IMAGE} parameter that
     *                    this field fills a part of, or null for a field of its own
     * @param objectRequired true when the relay rejects the call without that parameter, thus
     *                    the user must fill at least one part of it
     * @param min         the smallest number the bot accepts, or null for no limit
     * @param max         the largest number the bot accepts, or null for no limit
     */
    public record FormField(
            String name,
            String label,
            FieldKind kind,
            ParamType type,
            boolean required,
            String choices,
            String source,
            String description,
            String object,
            boolean objectRequired,
            Double min,
            Double max) {

        /** A field of its own, which fills no object key. */
        public FormField(String name, String label, FieldKind kind, ParamType type, boolean required,
                         String choices, String source, String description) {
            this(name, label, kind, type, required, choices, source, description, null, false, null, null);
        }
    }

    /**
     * One input the engine cannot collect yet.
     *
     * @param name   the wire name
     * @param reason plain text that says why, for a log line or a raw form
     */
    public record UnsupportedParam(String name, String reason) {
    }

    // ---------------------------------------------------------------- reading

    /** The fields split into modals of at most {@value #MAX_MODAL_FIELDS} components. */
    public List<List<FormField>> steps() {
        List<List<FormField>> out = new ArrayList<>();
        for (int i = 0; i < fields.size(); i += MAX_MODAL_FIELDS) {
            out.add(List.copyOf(fields.subList(i, Math.min(fields.size(), i + MAX_MODAL_FIELDS))));
        }
        return List.copyOf(out);
    }

    /** One field by wire name, or null. */
    public FormField field(String name) {
        return fields.stream().filter(f -> f.name().equals(name)).findFirst().orElse(null);
    }

    /** True when the engine names an input it cannot collect. */
    public boolean hasGaps() {
        return !unsupported.isEmpty();
    }

    // --------------------------------------------------------------- building

    /**
     * Works out what a capability needs from the user.
     *
     * <p>A parameter the overlay does not list falls into one of two cases. The
     * relay demands it, and the plan adds a fallback field so the form still
     * works. The relay does not demand it, and the plan leaves it out, which is
     * what {@code docs/OVERLAY-SCHEMA.md} asks for.
     *
     * @param capability the generated operation
     * @param overlay    the hand-maintained entry for it
     */
    public static ParamPlan of(Capability capability, CapabilityOverlay overlay) {
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(overlay, "overlay");

        List<ContextParam> context = new ArrayList<>();
        List<PickerStep> pickers = new ArrayList<>();
        List<FormField> required = new ArrayList<>();
        List<FormField> optional = new ArrayList<>();
        List<UnsupportedParam> unsupported = new ArrayList<>();

        for (ParamSpec spec : capability.distinctParams()) {
            String name = spec.name();
            if (TRANSPORT_PARAMS.contains(name)) {
                continue;
            }
            ParamOverlay entry = overlay.param(name);
            if (spec.in() == In.HEADER) {
                unsupported.add(new UnsupportedParam(name,
                        "the relay client sends no custom request headers"));
                continue;
            }
            if (entry != null && entry.from() == ParamSource.CONST) {
                context.add(new ContextParam(name, ParamSource.CONST, entry.value(), spec.required()));
                continue;
            }
            if (entry != null && entry.from() == ParamSource.OBJECT) {
                if (spec.type() != ParamType.OBJECT || spec.in() != In.BODY) {
                    unsupported.add(new UnsupportedParam(name,
                            "an object source sends a JSON object in the body, and the relay wants a "
                                    + spec.type().name().toLowerCase(java.util.Locale.ROOT) + " in the "
                                    + spec.in().name().toLowerCase(java.util.Locale.ROOT) + " here"));
                    continue;
                }
                for (ParamOverlay.ObjectKey key : entry.keys()) {
                    FormField field = new FormField(objectField(name, key.key()), key.displayLabel(),
                            FieldKind.NUMBER, ParamType.NUMBER, false, null, null, spec.description(),
                            name, spec.required(), key.min(), key.max());
                    (spec.required() ? required : optional).add(field);
                }
                continue;
            }
            if (entry != null && entry.from() == ParamSource.LIST) {
                if (spec.type() != ParamType.ARRAY || spec.in() != In.BODY) {
                    unsupported.add(new UnsupportedParam(name,
                            "a list source sends a JSON array in the body, and the relay wants a "
                                    + spec.type().name().toLowerCase(java.util.Locale.ROOT) + " in the "
                                    + spec.in().name().toLowerCase(java.util.Locale.ROOT) + " here"));
                    continue;
                }
                for (int i = 1; i <= entry.count(); i++) {
                    FormField field = new FormField(listField(name, i), entry.displayLabel() + " " + i,
                            FieldKind.TEXT, ParamType.STRING, false, null, null, spec.description(),
                            name, spec.required(), null, null);
                    (spec.required() ? required : optional).add(field);
                }
                continue;
            }
            if (entry != null && entry.from() == ParamSource.SUGGEST) {
                if (!spec.type().isScalar()) {
                    unsupported.add(new UnsupportedParam(name,
                            "a suggest source sends one value, and the relay wants a JSON "
                                    + spec.type().name().toLowerCase(java.util.Locale.ROOT) + " here"));
                    continue;
                }
                List<FormField> target = spec.required() ? required : optional;
                target.add(new FormField(name, entry.displayLabel(), FieldKind.SUGGEST, spec.type(), false,
                        entry.choices(), null, spec.description(), name, spec.required(), null, null));
                target.add(new FormField(otherField(name), "Other " + lowerFirst(entry.displayLabel()),
                        FieldKind.TEXT, spec.type(), false, null, null, spec.description(), name,
                        spec.required(), null, null));
                continue;
            }
            if (entry != null && entry.from() == ParamSource.IMAGE) {
                if (spec.type() != ParamType.STRING) {
                    unsupported.add(new UnsupportedParam(name,
                            "an image source sends a path, and the relay wants a JSON "
                                    + spec.type().name().toLowerCase(java.util.Locale.ROOT) + " here"));
                    continue;
                }
                List<FormField> target = spec.required() ? required : optional;
                target.add(new FormField(name, entry.displayLabel(), FieldKind.TEXT, spec.type(), false,
                        null, null, spec.description(), name, spec.required(), null, null));
                target.add(new FormField(fileField(name), IMAGE_FILE_LABEL, FieldKind.ATTACHMENT,
                        spec.type(), false, null, null, spec.description(), name, spec.required(), null, null));
                continue;
            }
            boolean multi = entry != null && entry.from() == ParamSource.MULTI;
            if (multi && spec.type() != ParamType.ARRAY) {
                unsupported.add(new UnsupportedParam(name,
                        "a multi select sends a JSON array, and the relay wants a "
                                + spec.type().name().toLowerCase(java.util.Locale.ROOT) + " here"));
                continue;
            }
            if (multi && spec.in() != In.BODY) {
                unsupported.add(new UnsupportedParam(name,
                        "a multi select sends a JSON array in the body, and the relay wants this value in the "
                                + spec.in().name().toLowerCase(java.util.Locale.ROOT)));
                continue;
            }
            // A picker gives one value, and the executor sends it as an array of one.
            boolean pickedList = entry != null && entry.from() == ParamSource.PICK
                    && spec.type() == ParamType.ARRAY && spec.in() == In.BODY;
            if (!spec.type().isScalar() && !multi && !pickedList) {
                if (spec.required() || entry != null) {
                    unsupported.add(new UnsupportedParam(name,
                            "the relay wants a JSON " + spec.type().name().toLowerCase(java.util.Locale.ROOT)
                                    + " here, and no form collects one yet"));
                }
                continue;
            }
            if (entry == null) {
                if (spec.required()) {
                    required.add(fallbackField(spec));
                }
                continue;
            }
            switch (entry.from()) {
                case ACTIVE_ACTOR, USER ->
                        context.add(new ContextParam(name, entry.from(), null, spec.required()));
                // The relay can take a name in place of the uuid, thus it marks the uuid
                // optional. The menu offers the picker alone, so a pick that the overlay does
                // not mark optional is required here.
                case PICK ->
                        pickers.add(new PickerStep(name, entry.displayLabel(), entry.source(),
                                spec.required() || !entry.optional()));
                // The file is the point of the call, thus the form always asks for it.
                case ATTACHMENT -> required.add(new FormField(name, entry.displayLabel(), FieldKind.ATTACHMENT,
                        spec.type(), true, null, null, spec.description()));
                default -> {
                    FormField field = new FormField(name, entry.displayLabel(), FieldKind.of(entry.from()),
                            spec.type(), spec.required(), entry.choices(), entry.source(),
                            spec.description());
                    (field.required() ? required : optional).add(field);
                }
            }
        }

        List<FormField> ordered = new ArrayList<>(required);
        ordered.addAll(optional);
        return new ParamPlan(capability.id(), context, pickers, ordered, unsupported);
    }

    private static String lowerFirst(String text) {
        if (text.length() > 1 && Character.isUpperCase(text.charAt(0)) && Character.isLowerCase(text.charAt(1))) {
            return Character.toLowerCase(text.charAt(0)) + text.substring(1);
        }
        return text;
    }

    /**
     * The field for a required parameter the overlay forgot.
     *
     * <p>The plan keeps the capability reachable rather than dropping it. The
     * drift test and {@link CapabilityRegistry#problems()} both report the gap.
     */
    private static FormField fallbackField(ParamSpec spec) {
        return new FormField(spec.name(), ParamLabels.humanize(spec.name()), FieldKind.of(spec.type()),
                spec.type(), true, null, null, spec.description());
    }
}
