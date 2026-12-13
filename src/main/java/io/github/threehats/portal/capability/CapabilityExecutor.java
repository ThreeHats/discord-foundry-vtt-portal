package io.github.threehats.portal.capability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.format.FoundryHtml;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.relay.RelayException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns one {@link CapabilityRequest} into one relay call.
 *
 * <p>The executor is the single place that builds a request out of registry
 * data. It fills the path template, splits the rest of the values between the
 * query string and the body, and gives each value the type the OpenAPI document
 * declares.
 *
 * <p>Three rules hold for every call.
 *
 * <ul>
 *   <li>The executor attaches {@code userId} from the verified link of the
 *       invoking user. The Foundry module runs in a GM browser, and
 *       {@code userId} is the claim that lowers the authority of a call. The
 *       module wraps its permission checks in {@code if (user) { ... }}, so a
 *       call without the claim skips them. A call with no valid link is
 *       refused, at every access level.</li>
 *   <li>A capability the guild API key has no scope for is refused before the
 *       call, and the message names the missing scope. While the bot has no
 *       scope list for the key, every GM and destructive capability is
 *       refused.</li>
 *   <li>A failure maps its status onto a sentence a player can act on. Only
 *       a 400, 403 or 422 also quotes the relay reason, and only when
 *       {@link io.github.threehats.portal.format.RelayText} accepts it as a
 *       sentence for a reader. Other relay bodies are logged and dropped.</li>
 * </ul>
 */
@ApplicationScoped
public class CapabilityExecutor {

    /** Parses a fixed JSON value from the overlay. See {@link #putJson}. */
    private static final ObjectMapper mapper = new ObjectMapper();

    private static final Logger log = Logger.getLogger(CapabilityExecutor.class);

    /** The methods {@code FoundryRelayClient} can send. */
    public static final Set<String> SUPPORTED_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");

    /** Text a user may type for a true boolean. */
    private static final Set<String> TRUE_WORDS = Set.of("true", "yes", "y", "1", "on");

    /** Text a user may type for a false boolean. */
    private static final Set<String> FALSE_WORDS = Set.of("false", "no", "n", "0", "off");

    @Inject
    FoundryRelayClient relay;

    @Inject
    AttachmentInput attachments;

    public CapabilityExecutor() {
    }

    /** Builds an executor around a client, for a test that needs no container. */
    CapabilityExecutor(FoundryRelayClient relay) {
        this.relay = relay;
    }

    /** Builds an executor that can also upload a file, for a test that needs no container. */
    CapabilityExecutor(FoundryRelayClient relay, AttachmentInput attachments) {
        this.relay = relay;
        this.attachments = attachments;
    }

    /** True when the relay client can send the method this capability uses. */
    public static boolean canSend(Capability capability) {
        return capability != null && SUPPORTED_METHODS.contains(capability.method());
    }

    /**
     * Runs one capability.
     *
     * @param request the operation, the collected values and the guild connection
     * @return the normalized answer
     * @throws CapabilityException with a message written for the user to read
     */
    public CapabilityResult execute(CapabilityRequest request) {
        Capability capability = request.capability();
        String label = request.label();

        requireLink(request, label);
        requireAccess(request, label);
        requireScope(request, label);
        if (!canSend(capability)) {
            throw new CapabilityException(CapabilityException.Kind.UNSUPPORTED,
                    "**" + label + "** uses the HTTP " + capability.method()
                            + " method. The bot cannot send that method yet.");
        }
        String fileParam = attachmentParam(request);
        if (fileParam != null) {
            return upload(request, fileParam, label);
        }

        Map<String, String> pathValues = new LinkedHashMap<>();
        Map<String, String> query = new LinkedHashMap<>();
        Map<String, Object> body = new LinkedHashMap<>();
        collect(request, pathValues, query, body);
        attachUserId(request, query, body);

        String path = fillPath(capability, pathValues, label);
        log.debugf("Capability %s calls %s %s", capability.id(), capability.method(), path);

        try {
            return send(request, path, query, body);
        } catch (RelayException e) {
            throw translate(e, label, "GET".equals(capability.method()));
        }
    }

    // ------------------------------------------------------------- gatekeeping

    /**
     * Refuses a call that the guild key cannot make.
     *
     * <p>When the bot has no scope list for the key yet, a player call still runs, and the relay
     * refuses it if the key lacks the scope. A GM or destructive call does not run until a
     * {@code GET /key} read fills the list.
     */
    private static void requireScope(CapabilityRequest request, String label) {
        Capability capability = request.capability();
        GrantedScopes scopes = request.scopes();
        AccessLevel needed = request.overlay().access();
        if (!scopes.known() && needed != null && needed != AccessLevel.PLAYER) {
            throw new CapabilityException(CapabilityException.Kind.MISSING_SCOPE,
                    "The bot has not read the scopes of the relay key for this server yet, so **" + label
                            + "** cannot run. Try again in a few minutes. If this message stays:\n"
                            + Texts.REPAIR_RELAY);
        }
        if (capability.hasScope() && !scopes.grants(capability.scope())) {
            throw new CapabilityException(CapabilityException.Kind.MISSING_SCOPE,
                    "The relay key for this server does not grant the `" + capability.scope()
                            + "` scope, so **" + label + "** cannot run. " + Texts.REPAIR_RELAY);
        }
    }

    /** The reason the relay gave, when it reads like a sentence for a person. */
    private static String relayReason(RelayException failure) {
        return RelayText.reason(failure);
    }

    /** Renders the relay reason as a quote, so it reads as the relay speaking. */
    private static String quote(String reason) {
        return "> " + reason;
    }

    private static String detailLine(String reason) {
        return reason == null ? " Your Foundry user does not have permission for that action."
                : "\n" + quote(reason);
    }

    /**
     * Refuses a caller who does not hold the level the entry demands.
     *
     * <p>The menu hides an entry the reader may not run, but a hidden control is not a
     * boundary. Discord sends the component id back from the client, and a user can replay
     * one. The executor therefore tests the level again for every call.
     */
    private static void requireAccess(CapabilityRequest request, String label) {
        AccessLevel needed = request.overlay().access();
        if (request.callerAccessOrPlayer().permits(needed)) return;
        // A code link with an unknown role can be the link of a GM.
        boolean roleUnknown = request.isLinked() && !request.link().roleKnown();
        throw new CapabilityException(CapabilityException.Kind.PERMISSION,
                roleUnknown ? Texts.roleUnknown(label) : Texts.notGm(label));
    }

    /**
     * Refuses a call that cannot carry the claim that lowers its authority.
     *
     * <p>Every level needs the link. A player call acts as that player. A GM call needs a code
     * link to a GM user, which {@link #requireAccess} tests. A destructive call has one more
     * reason: the Foundry module wraps its permission checks in {@code if (user) { … }}, thus
     * an unclaimed delete of a folder removes its contents with no check at all.
     *
     * <p>A link that a GM made stops when its Foundry user gets role 3 or 4. The call would
     * carry that user id, and the module would give it GM authority.
     */
    private static void requireLink(CapabilityRequest request, String label) {
        CallerLink link = request.link();
        if (link == null) {
            throw new CapabilityException(CapabilityException.Kind.NOT_LINKED, Texts.NO_LINK);
        }
        if (!link.valid()) {
            throw new CapabilityException(CapabilityException.Kind.NOT_LINKED,
                    link.roleKnown() ? Texts.gmLinkEnded(label) : Texts.roleUnknown(label));
        }
    }

    // ---------------------------------------------------------------- building

    /** Sorts every declared input into the path, the query string or the body. */
    private void collect(
            CapabilityRequest request,
            Map<String, String> pathValues,
            Map<String, String> query,
            Map<String, Object> body) {

        Capability capability = request.capability();
        String label = request.label();

        for (ParamSpec spec : capability.distinctParams()) {
            String name = spec.name();
            if (ParamPlan.TRANSPORT_PARAMS.contains(name)) {
                continue;
            }
            ParamOverlay entry = request.overlay().param(name);
            if (entry != null && entry.from() == ParamSource.OBJECT) {
                putObject(request, spec, entry, body);
                continue;
            }
            if (entry != null && entry.from() == ParamSource.LIST) {
                putList(request, spec, entry, body);
                continue;
            }
            String raw = rawValue(request, name);
            if (raw == null || raw.isBlank()) {
                if (spec.required() || isMulti(request, name)) {
                    throw new CapabilityException(CapabilityException.Kind.MISSING_VALUE,
                            "**" + fieldLabel(request, name) + "** is required for **" + label
                                    + "**, and no value arrived. Open the form again and fill it in.");
                }
                continue;
            }
            if (spec.in() == In.HEADER) {
                throw new CapabilityException(CapabilityException.Kind.UNSUPPORTED,
                        "**" + label + "** needs the `" + name
                                + "` HTTP header, and the bot cannot send one.");
            }
            if (!spec.type().isScalar()) {
                // Two exceptions pass the guard. A fixed overlay value is the first: an overlay
                // author writes a const, thus the value is already known and already correct.
                // This is what lets an operation whose input is a list of section names reach
                // a hub at all. A multi select or a picker is the second: the reader picks
                // from a list, and the bot builds the array of strings itself. A picker gives
                // an array of one. A reader cannot send any other JSON value.
                if (isConst(request, name)) {
                    putJson(request, spec, raw.trim(), label, pathValues, query, body);
                    continue;
                }
                if ((isMulti(request, name) || isPick(request, name))
                        && spec.type() == ParamType.ARRAY && spec.in() == In.BODY) {
                    // An empty list asks the module to do nothing, and it then reports
                    // success. Thus a multi select needs one pick, even when the document
                    // marks the input as optional.
                    ArrayNode picked = picks(raw.trim(), fieldLabel(request, name));
                    if (picked.isEmpty()) {
                        throw new CapabilityException(CapabilityException.Kind.MISSING_VALUE,
                                "**" + fieldLabel(request, name) + "** is required for **" + label
                                        + "**, and no value arrived. Open the form again and fill it in.");
                    }
                    body.put(name, picked);
                    continue;
                }
                throw new CapabilityException(CapabilityException.Kind.UNSUPPORTED,
                        "**" + label + "** needs a JSON value for **" + fieldLabel(request, name)
                                + "**. The bot cannot build one yet.");
            }
            String text = escapesHtml(request, name) ? FoundryHtml.escape(raw.trim()) : raw.trim();
            Object value = coerce(text, spec.type(), fieldLabel(request, name));
            switch (spec.in()) {
                case PATH -> pathValues.put(name, String.valueOf(value));
                case BODY -> body.put(name, value);
                default -> query.put(name, queryText(value));
            }
        }
    }

    /** True when Foundry shows this input as HTML, thus a reader's markup must arrive as text. */
    private static boolean escapesHtml(CapabilityRequest request, String name) {
        ParamOverlay entry = request.overlay().param(name);
        return entry != null && entry.escapeHtml();
    }

    /** True when the overlay fixes this input, thus no reader chose the value. */
    private static boolean isConst(CapabilityRequest request, String name) {
        ParamOverlay entry = request.overlay().param(name);
        return entry != null && entry.from() == ParamSource.CONST;
    }

    /** True when the reader picks this input in a multi select, thus the value is a list. */
    private static boolean isMulti(CapabilityRequest request, String name) {
        ParamOverlay entry = request.overlay().param(name);
        return entry != null && entry.from() == ParamSource.MULTI;
    }

    /** True when the reader picks this input in the paged picker, thus the value is one id. */
    private static boolean isPick(CapabilityRequest request, String name) {
        ParamOverlay entry = request.overlay().param(name);
        return entry != null && entry.from() == ParamSource.PICK;
    }

    /**
     * Reads the picks of a multi select or a picker as a JSON array of strings.
     *
     * <p>The menu stores several picks as a JSON array. A picker of one value stores the id
     * alone, which becomes an array of one.
     */
    static ArrayNode picks(String raw, String label) {
        ArrayNode out = mapper.createArrayNode();
        if (raw.startsWith("[")) {
            JsonNode parsed;
            try {
                parsed = mapper.readTree(raw);
            } catch (JsonProcessingException e) {
                throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                        "**" + label + "** must be a list of values. " + Texts.gave(raw), e);
            }
            for (JsonNode item : parsed) {
                if (!item.isTextual() || item.asText().isBlank()) {
                    throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                            "**" + label + "** must be a list of values. " + Texts.gave(raw));
                }
                out.add(item.asText().trim());
            }
            return out;
        }
        out.add(raw);
        return out;
    }

    /**
     * Builds a JSON object from the number field of each key.
     *
     * <p>A key the user left empty is left out of the object. An object with no key is left
     * out of the call, and a required one stops the call. A value under the name of the object
     * itself is ignored, thus a reader cannot send a JSON value of their own.
     */
    private static void putObject(CapabilityRequest request, ParamSpec spec, ParamOverlay entry,
                                  Map<String, Object> body) {
        String label = request.label();
        if (spec.type() != ParamType.OBJECT || spec.in() != In.BODY) {
            throw new CapabilityException(CapabilityException.Kind.UNSUPPORTED,
                    "**" + label + "** needs a different value for **" + entry.displayLabel()
                            + "**. The bot cannot build one yet.");
        }
        ObjectNode object = mapper.createObjectNode();
        for (ParamOverlay.ObjectKey key : entry.keys()) {
            String raw = request.values().get(ParamPlan.objectField(spec.name(), key.key()));
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String text = raw.trim();
            Object value = parseNumber(text, key.displayLabel());
            double number = ((Number) value).doubleValue();
            if (key.min() != null && number < key.min()) {
                throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                        "**" + key.displayLabel() + "** must be " + bound(key.min())
                                + " or more. " + Texts.gave(text));
            }
            if (key.whole() && !(value instanceof Long)) {
                throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                        "**" + key.displayLabel() + "** must be a whole number. " + Texts.gave(text));
            }
            if (key.max() != null && number > key.max()) {
                throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                        "**" + key.displayLabel() + "** must be " + bound(key.max())
                                + " or less. " + Texts.gave(text));
            }
            if (value instanceof Long whole) {
                object.put(key.key(), whole);
            } else {
                object.put(key.key(), number);
            }
        }
        if (object.isEmpty()) {
            if (spec.required()) {
                throw new CapabilityException(CapabilityException.Kind.MISSING_VALUE,
                        "**" + label + "** needs a value in at least one field of **" + entry.displayLabel()
                                + "**, and no value arrived. Open the form again and fill one in.");
            }
            return;
        }
        body.put(spec.name(), object);
    }

    /**
     * Builds a JSON array from the text fields of a list, in form order.
     *
     * <p>An empty field is left out of the array. An array with no entry is left out of the
     * call, and a required one stops the call. A value under the name of the list itself is
     * ignored, thus a reader cannot send a JSON value of their own.
     */
    private static void putList(CapabilityRequest request, ParamSpec spec, ParamOverlay entry,
                                Map<String, Object> body) {
        String label = request.label();
        if (spec.type() != ParamType.ARRAY || spec.in() != In.BODY) {
            throw new CapabilityException(CapabilityException.Kind.UNSUPPORTED,
                    "**" + label + "** needs a different value for **" + entry.displayLabel()
                            + "**. The bot cannot build one yet.");
        }
        ArrayNode list = mapper.createArrayNode();
        for (int i = 1; i <= entry.count(); i++) {
            String raw = request.values().get(ParamPlan.listField(spec.name(), i));
            if (raw != null && !raw.isBlank()) {
                list.add(raw.trim());
            }
        }
        if (list.isEmpty()) {
            if (spec.required()) {
                throw new CapabilityException(CapabilityException.Kind.MISSING_VALUE,
                        "**" + label + "** needs a value in at least one field of **" + entry.displayLabel()
                                + "**, and no value arrived. Open the form again and fill one in.");
            }
            return;
        }
        body.put(spec.name(), list);
    }

    private static String bound(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    /**
     * Writes a fixed JSON value where the document declares it.
     *
     * <p>A query string carries the text as written, which is what the relay reads. A body
     * carries a real JSON value, thus the text is parsed first. A const that is not valid
     * JSON is a fault in the overlay and not in the call, thus the message names the file.
     */
    private void putJson(CapabilityRequest request, ParamSpec spec, String raw, String label,
                         Map<String, String> pathValues, Map<String, String> query,
                         Map<String, Object> body) {
        if (spec.in() == In.BODY) {
            try {
                body.put(spec.name(), mapper.readTree(raw));
            } catch (JsonProcessingException e) {
                throw new CapabilityException(CapabilityException.Kind.UNSUPPORTED,
                        "**" + label + "** has a fixed value for **" + fieldLabel(request, spec.name())
                                + "** that is not JSON. Correct the entry in overlay.json.");
            }
            return;
        }
        if (spec.in() == In.PATH) {
            pathValues.put(spec.name(), raw);
            return;
        }
        query.put(spec.name(), raw);
    }

    /** A fixed overlay value wins, so a caller cannot replace a safety default. */
    private String rawValue(CapabilityRequest request, String name) {
        ParamOverlay entry = request.overlay().param(name);
        if (entry != null && entry.from() == ParamSource.CONST) {
            return entry.value();
        }
        if (entry != null && entry.from() == ParamSource.SUGGEST) {
            return suggestValue(request, name);
        }
        if (entry != null && entry.from() == ParamSource.IMAGE) {
            return imageValue(request, name);
        }
        return request.values().get(name);
    }

    /**
     * The typed path or URL, or the Foundry path of the attached file after the upload.
     *
     * <p>The upload runs as the linked Foundry user, before the call that uses the path.
     */
    private String imageValue(CapabilityRequest request, String name) {
        String typed = request.values().get(name);
        AttachmentInput.Attachment file =
                AttachmentInput.Attachment.fromJson(request.values().get(ParamPlan.fileField(name)));
        boolean hasText = typed != null && !typed.isBlank();
        if (hasText && file != null) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "Give a path or URL in **" + fieldLabel(request, name) + "**, or attach a file in **"
                            + ParamPlan.IMAGE_FILE_LABEL + "**. Give one of the two, not both.");
        }
        if (file == null) {
            return typed;
        }
        try {
            return AttachmentInput.imagePath(
                    attachments.uploadToWorldFolder(request.guild(), file, request.foundryUserId()));
        } catch (RelayException e) {
            throw translate(e, request.label());
        }
    }

    /**
     * The chosen suggestion, or the typed text when the user chose "Other" or no suggestion.
     *
     * <p>The bot accepts any text here. The suggestions help the user, and they do not limit
     * the value.
     */
    private static String suggestValue(CapabilityRequest request, String name) {
        String picked = request.values().get(name);
        if (picked != null && !picked.isBlank() && !ParamPlan.OTHER_CHOICE.equals(picked.trim())) {
            return picked;
        }
        return request.values().get(ParamPlan.otherField(name));
    }

    private static String fieldLabel(CapabilityRequest request, String name) {
        ParamOverlay entry = request.overlay().param(name);
        return entry != null ? entry.displayLabel() : ParamLabels.humanize(name);
    }

    /**
     * Attaches the claim that lowers the authority of the call.
     *
     * <p>The value goes where the document declares it, which is the body for a
     * method that carries one and the query string otherwise.
     */
    private static void attachUserId(CapabilityRequest request, Map<String, String> query, Map<String, Object> body) {
        ParamSpec spec = null;
        for (ParamSpec candidate : request.capability().distinctParams()) {
            if (ParamPlan.USER_ID.equals(candidate.name())) {
                spec = candidate;
                break;
            }
        }
        if (spec != null && spec.in() == In.BODY) {
            body.put(ParamPlan.USER_ID, request.foundryUserId());
        } else {
            query.put(ParamPlan.USER_ID, request.foundryUserId());
        }
    }

    /**
     * Replaces every {@code {name}} slot in the path template.
     *
     * <p>Each value is percent encoded. A value the user typed must not be able
     * to add a path segment or a query string of its own. Encoding keeps
     * {@code .} and {@code ..} as they are. The HTTP client then removes
     * segments of the path. The method refuses these values and an empty value.
     */
    private static String fillPath(Capability capability, Map<String, String> values, String label) {
        String path = capability.pathTemplate();
        for (Map.Entry<String, String> value : values.entrySet()) {
            String text = value.getValue();
            if (text == null || text.isEmpty() || ".".equals(text) || "..".equals(text)) {
                throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                        "**" + label + "** cannot use \"" + (text == null ? "" : text) + "\" as `"
                                + value.getKey() + "`. Choose a different value.");
            }
            path = path.replace("{" + value.getKey() + "}", FoundryRelayClient.pathSegment(text));
        }
        int open = path.indexOf('{');
        if (open >= 0) {
            int close = path.indexOf('}', open);
            String missing = close > open ? path.substring(open + 1, close) : path.substring(open + 1);
            throw new CapabilityException(CapabilityException.Kind.MISSING_VALUE,
                    "**" + label + "** needs a value for `" + missing
                            + "` in its relay path, and none arrived. Open the form again and fill it in.");
        }
        return path;
    }

    // ---------------------------------------------------------------- coercion

    /**
     * Turns text from Discord into the type the relay declares.
     *
     * @throws CapabilityException naming the field, so a
     *         {@link NumberFormatException} never reaches the user
     */
    static Object coerce(String raw, ParamType type, String label) {
        return switch (type) {
            case INTEGER -> parseInteger(raw, label);
            case NUMBER -> parseNumber(raw, label);
            case BOOLEAN -> parseBoolean(raw, label);
            default -> raw;
        };
    }

    private static Object parseInteger(String raw, String label) {
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException e) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "**" + label + "** must be a whole number. " + Texts.gave(raw), e);
        }
    }

    /**
     * A number as a person writes it: digits, with an optional sign and an optional fraction.
     * The digits before or after the point can be absent, as in {@code .5} for a volume.
     * {@code Double.parseDouble} also reads a type suffix, a hex float and an exponent, and a
     * reader who types {@code 5d} means a dice formula and not the number 5.
     */
    private static final Pattern PLAIN_NUMBER = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)");

    /** 2^53. Each whole number below it has a double of its own. */
    private static final double MAX_NUMBER = 9.007199254740992E15;

    private static Object parseNumber(String raw, String label) {
        if (!PLAIN_NUMBER.matcher(raw).matches()) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "**" + label + "** must be a number. " + Texts.gave(raw));
        }
        double parsed;
        try {
            parsed = Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "**" + label + "** must be a number. " + Texts.gave(raw), e);
        }
        if (Double.isNaN(parsed) || Double.isInfinite(parsed)) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "**" + label + "** must be a number. " + Texts.gave(raw));
        }
        // From 2^53, a double cannot hold each whole number. The value would change with no
        // message, and a larger one would go out with an exponent.
        if (Math.abs(parsed) >= MAX_NUMBER) {
            throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "**" + label + "** is too large. " + Texts.gave(raw));
        }
        // A whole number reads better as 5 than as 5.0, in the body and in the query string.
        if (parsed == Math.rint(parsed)) {
            return (long) parsed;
        }
        return parsed;
    }

    private static Object parseBoolean(String raw, String label) {
        String text = raw.toLowerCase(Locale.ROOT);
        if (TRUE_WORDS.contains(text)) {
            return Boolean.TRUE;
        }
        if (FALSE_WORDS.contains(text)) {
            return Boolean.FALSE;
        }
        throw new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                "**" + label + "** must be yes or no. " + Texts.gave(raw));
    }

    private static String queryText(Object value) {
        return String.valueOf(value);
    }

    // --------------------------------------------------------------- transport

    private CapabilityResult send(
            CapabilityRequest request,
            String path,
            Map<String, String> query,
            Map<String, Object> body) {

        Capability capability = request.capability();
        GuildConfig guild = request.guild();
        RenderKind render = request.overlay().render();

        if (capability.binaryResponse()) {
            return CapabilityResult.ofBytes(capability.id(), render, relay.getRawBytes(guild, path, query));
        }
        JsonNode response = switch (capability.method()) {
            case "GET" -> relay.get(guild, path, query);
            case "POST" -> relay.post(guild, path, body, query);
            case "PUT" -> relay.put(guild, path, body, query);
            case "PATCH" -> relay.patch(guild, path, body, query);
            default -> relay.delete(guild, path, body, query);
        };
        return CapabilityResult.ofJson(capability.id(), render, FoundryRelayClient.unwrap(response));
    }

    /** The parameter that takes a file, or null when the capability takes none. */
    private static String attachmentParam(CapabilityRequest request) {
        for (Map.Entry<String, ParamOverlay> param : request.overlay().params().entrySet()) {
            if (param.getValue().from() == ParamSource.ATTACHMENT) {
                return param.getKey();
            }
        }
        return null;
    }

    /**
     * Uploads the file of a file field to the upload folder of the world.
     *
     * <p>The bot sends the file itself, with the binary transport, thus no other form value
     * goes to the relay. The upload runs as the linked Foundry user.
     */
    private CapabilityResult upload(CapabilityRequest request, String param, String label) {
        AttachmentInput.Attachment file = AttachmentInput.Attachment.fromJson(request.values().get(param));
        if (file == null) {
            throw new CapabilityException(CapabilityException.Kind.MISSING_VALUE,
                    "**" + fieldLabel(request, param) + "** is required for **" + label
                            + "**, and no file arrived. Open the form again and attach a file.");
        }
        Capability capability = request.capability();
        try {
            JsonNode response = attachments.uploadToWorldFolder(request.guild(), file, request.foundryUserId());
            return CapabilityResult.ofJson(capability.id(), request.overlay().render(),
                    FoundryRelayClient.unwrap(response));
        } catch (RelayException e) {
            throw translate(e, label);
        }
    }

    // ----------------------------------------------------------------- failure

    /** The text of the Foundry module for a {@code userId} that the world does not have. */
    private static final Pattern UNKNOWN_USER = Pattern.compile("^User not found(: .*)?$", Pattern.DOTALL);

    /**
     * True when the module refused the user of the call.
     *
     * <p>The test is on the start of the text. The module puts names and typed values in its
     * other texts, and such a value can hold the same words.
     */
    private static boolean isUnknownUser(String relayText) {
        return relayText != null && UNKNOWN_USER.matcher(relayText.trim()).matches();
    }

    /**
     * Maps a relay failure onto a sentence the user can act on.
     *
     * <p>A 400, 403 or 422 quotes the relay reason when {@code RelayText} accepts
     * it, because the Foundry module writes that refusal for a reader. Every other
     * body is logged at debug and dropped: it can name paths and Foundry internals
     * that no player should read.
     */
    static CapabilityException translate(RelayException failure, String label) {
        return translate(failure, label, false);
    }

    /**
     * @param read true when the call only reads the world. An answer that is too large then
     *             needs a smaller request, and no look in Foundry.
     */
    static CapabilityException translate(RelayException failure, String label, boolean read) {
        int status = failure.getHttpStatus();
        log.debugf(failure, "Relay call for %s failed with status %d", label, status);

        if (failure.isKeyBound()) {
            return new CapabilityException(CapabilityException.Kind.PERMISSION, Texts.keyBound(label), failure);
        }
        if (failure.isAnswerTooLarge() && read) {
            return new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                    "The answer of the relay for **" + label + "** is larger than the bot can read. "
                            + "Ask for less: set a shorter time range, or choose a smaller file.", failure);
        }
        if (failure.isAnswerTooLarge()) {
            return new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                    "The answer of the relay for **" + label + "** is too large for the bot. If the "
                            + "action changes the world, it can have run: look in Foundry before you "
                            + "run it again.", failure);
        }
        if (failure.isUnreadableAnswer()) {
            return new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                    "The relay gave an answer for **" + label + "** that the bot cannot read. The "
                            + "action may have run: look in Foundry before you run it again.", failure);
        }
        if (status == 0) {
            return new CapabilityException(CapabilityException.Kind.UNREACHABLE,
                    "The bot could not reach the relay. Check that the relay runs and that the "
                            + "Foundry world is connected.", failure);
        }
        if (status == 401) {
            return new CapabilityException(CapabilityException.Kind.PERMISSION,
                    "The relay refused the API key for this server. " + Texts.REPAIR_RELAY, failure);
        }
        if (status == 403) {
            String reason = relayReason(failure);
            if (reason != null && reason.toLowerCase(Locale.ROOT).contains("scope")) {
                return new CapabilityException(CapabilityException.Kind.MISSING_SCOPE,
                        "**" + label + "** needs a relay permission this server's key does not hold.\n"
                                + quote(reason) + "\n" + Texts.REPAIR_RELAY, failure);
            }
            return new CapabilityException(CapabilityException.Kind.PERMISSION,
                    "Foundry refused **" + label + "**." + detailLine(reason), failure);
        }
        if (status == 404) {
            return new CapabilityException(CapabilityException.Kind.NOT_FOUND,
                    "**" + label + "** found nothing to act on. The Foundry world may be offline, "
                            + "or the target no longer exists.", failure);
        }
        if (status == 408 || status == 504) {
            return new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                    "**" + label + "** took too long. The Foundry world may be busy or offline. "
                            + "Try again.", failure);
        }
        if (status == 409) {
            return new CapabilityException(CapabilityException.Kind.NOT_FOUND,
                    "**" + label + "** does not match the current state of the world. Open the panel "
                            + "again and try once more.", failure);
        }
        if (status == 429) {
            // The relay gives 429 for the limit of each minute and for the two limits of each
            // month: one of the key and one of the account. A wait does not help for a month
            // limit: only the owner of the relay account can raise it.
            String detail = failure.getMessage() == null ? "" : failure.getMessage().toLowerCase(Locale.ROOT);
            if (detail.contains("monthly")) {
                return new CapabilityException(CapabilityException.Kind.RATE_LIMITED,
                        "The relay key or the relay account of this server reached its monthly request "
                                + "limit, thus **" + label + "** cannot run. The limit starts again next "
                                + "month. The owner of the relay account can raise it.", failure);
            }
            return new CapabilityException(CapabilityException.Kind.RATE_LIMITED,
                    "The relay is rate limited. Wait a moment, then run **" + label + "** again.",
                    failure);
        }
        if (status == 400 || status == 422) {
            // A broken player link is the common cause, and the reader gave no values at all,
            // so "check the values you gave" sends them looking in the wrong place.
            if (isUnknownUser(failure.getMessage())) {
                return new CapabilityException(CapabilityException.Kind.NOT_LINKED,
                        "**" + label + "** ran as a Foundry user that this world does not have. "
                                + "Run `/link` to link your account again.", failure);
            }
            String reason = relayReason(failure);
            if (reason != null) {
                return new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                        "**" + label + "** did not run.\n" + quote(reason), failure);
            }
            return new CapabilityException(CapabilityException.Kind.BAD_VALUE,
                    "The relay rejected **" + label + "**. Check the values you gave, then try again.",
                    failure);
        }
        if (status >= 500) {
            return new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                    "The relay failed while it ran **" + label + "**. Try again, and tell the GM if "
                            + "the failure repeats.", failure);
        }
        return new CapabilityException(CapabilityException.Kind.RELAY_ERROR,
                "**" + label + "** failed. The relay answered with status " + status + ".", failure);
    }
}
