package io.github.threehats.portal.capability;

import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.menu.MenuHub;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Every relay operation the bot surfaces, ready for a menu.
 *
 * <p>The registry joins two sources. {@link GeneratedCapabilities} holds one row
 * per relay operation, generated from the OpenAPI document at build time.
 * {@code capabilities/overlay.json} holds the half that the document cannot say: the
 * hub, the group, the label, the access level, the renderer, and where each
 * value comes from. An operation with no overlay entry is not in the registry,
 * and {@code capabilities/capability-exclusions.json} records why.
 *
 * <p>Every list method takes a {@link ReaderFilter}. The filter hides an entry
 * that the reader may not run, that the guild API key has no scope for, or that
 * the connected game system does not support. A user therefore never reads an
 * action that must fail.
 *
 * <p>The registry loads once and never changes. It is safe to read from any
 * thread.
 */
@ApplicationScoped
public class CapabilityRegistry {

    private static final Logger log = Logger.getLogger(CapabilityRegistry.class);

    /** Hub order first, then group name, then label. This is the menu order. */
    private static final Comparator<CapabilityEntry> MENU_ORDER =
            Comparator.comparing((CapabilityEntry e) -> e.hub().ordinal())
                    .thenComparing(CapabilityEntry::group, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(CapabilityEntry::label, String.CASE_INSENSITIVE_ORDER);

    private List<CapabilityEntry> entries = List.of();
    private Map<String, CapabilityEntry> byId = Map.of();
    private Map<String, String> exclusions = Map.of();
    private List<String> problems = List.of();

    /**
     * Reads the overlay from the classpath.
     *
     * <p>A file that the loader cannot parse stops the bot: a malformed entry, or an unknown
     * hub, access level, renderer or source. A well-formed entry that does not agree with the
     * relay operations does not stop the bot. {@link #problems()} names it, and an entry with
     * no relay operation or with an exclusion drops out.
     */
    @PostConstruct
    void init() {
        adopt(OverlayLoader.fromClasspath());
        log.infof("Capability registry loaded: %d surfaced, %d excluded, %d of %d relay operations covered",
                entries.size(), exclusions.size(), coverage(), GeneratedCapabilities.all().size());
        for (String problem : problems) {
            log.warnf("Capability overlay problem: %s", problem);
        }
    }

    /** Builds a registry from a document a test supplies. */
    public static CapabilityRegistry of(OverlayDocument document) {
        CapabilityRegistry registry = new CapabilityRegistry();
        registry.adopt(document);
        return registry;
    }

    /** Joins the overlay onto the generated rows. */
    void adopt(OverlayDocument document) {
        List<CapabilityEntry> built = new ArrayList<>();
        List<String> found = new ArrayList<>();

        for (Map.Entry<String, CapabilityOverlay> item : document.entries().entrySet()) {
            String id = item.getKey();
            Capability capability = GeneratedCapabilities.byId(id);
            if (capability == null) {
                found.add(id + " has an overlay entry, but no relay operation carries that id. "
                        + "The relay probably renamed or removed the endpoint");
                continue;
            }
            if (document.exclusions().containsKey(id)) {
                found.add(id + " is in the overlay and on the exclusion list. The exclusion wins, "
                        + "so no panel shows the entry");
                continue;
            }
            CapabilityEntry entry = CapabilityEntry.of(capability, item.getValue());
            built.add(entry);
            found.addAll(inspect(entry));
        }

        built.sort(MENU_ORDER);
        Map<String, CapabilityEntry> index = new LinkedHashMap<>();
        built.forEach(e -> index.put(e.id(), e));
        for (CapabilityEntry entry : built) {
            found.addAll(followUpProblems(entry, index));
        }

        this.entries = List.copyOf(built);
        this.byId = Map.copyOf(index);
        this.exclusions = document.exclusions();
        this.problems = List.copyOf(found);
    }

    /** Reports what an entry cannot do, so a reader sees the gap in a log line. */
    private static List<String> inspect(CapabilityEntry entry) {
        List<String> found = new ArrayList<>();
        if (!CapabilityExecutor.canSend(entry.capability())) {
            found.add(entry.id() + " uses the HTTP " + entry.capability().method()
                    + " method, and the relay client cannot send that method yet");
        }
        for (ParamSpec spec : entry.capability().requiredParams()) {
            if (ParamPlan.TRANSPORT_PARAMS.contains(spec.name())) {
                continue;
            }
            if (entry.overlay().param(spec.name()) == null) {
                found.add(entry.id() + " needs \"" + spec.name()
                        + "\", and the overlay lists no source for it. The form falls back to a text field");
            }
        }
        for (String name : entry.overlay().params().keySet()) {
            if (entry.capability().param(name) == null) {
                found.add(entry.id() + " has an overlay parameter \"" + name + "\", and the relay operation "
                        + "has no parameter with that name. The bot does not send the value");
            }
        }
        for (ParamPlan.UnsupportedParam gap : entry.plan().unsupported()) {
            found.add(entry.id() + " cannot collect \"" + gap.name() + "\": " + gap.reason());
        }
        return found;
    }

    /** Names a follow-up that no button could run. */
    private static List<String> followUpProblems(CapabilityEntry entry, Map<String, CapabilityEntry> index) {
        CapabilityOverlay.FollowUp followUp = entry.overlay().followUp();
        if (followUp == null) {
            return List.of();
        }
        CapabilityEntry target = index.get(followUp.capability());
        if (target == null) {
            return List.of(entry.id() + " has a follow-up to " + followUp.capability()
                    + ", and the bot does not surface that capability. The answer shows no follow-up button");
        }
        boolean known = target.capability().distinctParams().stream()
                .anyMatch(spec -> spec.name().equals(followUp.param()));
        if (!known) {
            return List.of(entry.id() + " has a follow-up that fills \"" + followUp.param() + "\", and "
                    + followUp.capability() + " has no parameter with that name");
        }
        return List.of();
    }

    // ---------------------------------------------------------------- lookups

    /** Every surfaced entry, in menu order. */
    public List<CapabilityEntry> all() {
        return entries;
    }

    /** One entry by {@code operationId}, or null when the bot does not surface it. */
    public CapabilityEntry find(String id) {
        return id == null ? null : byId.get(id);
    }

    /** One entry by {@code operationId}. */
    public Optional<CapabilityEntry> lookup(String id) {
        return Optional.ofNullable(find(id));
    }

    /**
     * One entry that this reader may see.
     *
     * <p>Use this on the path from a Discord custom id to a call. A user who
     * edits a custom id cannot reach an entry the menu hid from them.
     */
    public Optional<CapabilityEntry> lookup(String id, ReaderFilter view) {
        return lookup(id).filter(view::shows);
    }

    /** Why each excluded operation stays out, keyed by {@code operationId}. */
    public Map<String, String> exclusions() {
        return exclusions;
    }

    /** Why one operation stays out, or null when it is not excluded. */
    public String exclusionReason(String id) {
        return id == null ? null : exclusions.get(id);
    }

    /** What the load found wrong in the overlay, as plain sentences. */
    public List<String> problems() {
        return problems;
    }

    /** How many relay operations the overlay and the exclusion list name together. */
    public int coverage() {
        return entries.size() + exclusions.size();
    }

    // --------------------------------------------------------------- listings

    /** Every entry this reader sees, in menu order. A hidden entry is not listed. */
    public List<CapabilityEntry> list(ReaderFilter view) {
        return listed().filter(view::shows).toList();
    }

    /** Every entry of one hub this reader sees, in menu order. */
    public List<CapabilityEntry> list(MenuHub hub, ReaderFilter view) {
        return listed().filter(e -> e.hub() == hub).filter(view::shows).toList();
    }

    /** Every entry of one group this reader sees, in menu order. */
    public List<CapabilityEntry> list(MenuHub hub, String group, ReaderFilter view) {
        return listed()
                .filter(e -> e.hub() == hub)
                .filter(e -> e.group().equalsIgnoreCase(group))
                .filter(view::shows)
                .toList();
    }

    /** The hubs that hold at least one entry this reader sees, in menu order. */
    public List<MenuHub> hubs(ReaderFilter view) {
        LinkedHashSet<MenuHub> found = new LinkedHashSet<>();
        listed().filter(view::shows).forEach(e -> found.add(e.hub()));
        return List.copyOf(found);
    }

    /** The groups of one hub that hold at least one entry this reader sees. */
    public List<String> groups(MenuHub hub, ReaderFilter view) {
        LinkedHashSet<String> found = new LinkedHashSet<>();
        list(hub, view).forEach(e -> found.add(e.group()));
        return List.copyOf(found);
    }

    /**
     * The entries that a menu may list.
     *
     * <p>A hidden entry stays out. {@link #find} and {@link #lookup} still give it, thus the
     * control or the follow-up button that runs it passes the same checks as a menu row.
     */
    private Stream<CapabilityEntry> listed() {
        return entries.stream().filter(e -> !e.hidden());
    }
}
