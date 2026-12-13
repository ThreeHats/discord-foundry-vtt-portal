package io.github.threehats.portal.capability;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The parsed content of the two overlay files.
 *
 * <p>{@link OverlayLoader} is the only place that reads JSON. Everything after
 * it works on typed records.
 *
 * @param entries    overlay entries, keyed by {@code operationId}, in file order
 * @param exclusions the reason each excluded id stays out, keyed by id
 */
public record OverlayDocument(Map<String, CapabilityOverlay> entries, Map<String, String> exclusions) {

    public OverlayDocument {
        entries = entries == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        exclusions = exclusions == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(exclusions));
    }

    /** How many ids the two files name together. */
    public int coverage() {
        return entries.size() + exclusions.size();
    }
}
