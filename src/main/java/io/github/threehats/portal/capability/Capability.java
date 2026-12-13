package io.github.threehats.portal.capability;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One relay REST operation, as a row of data.
 *
 * <p>Every field except {@link #binaryResponse()} comes straight from the
 * operation in the pinned relay {@code openapi.json}. The scope is its
 * {@code x-required-scope} key. The binary flag is hand-listed for the four
 * operations that answer with bytes although the document says
 * {@code application/json}.
 *
 * <p>Instances are generated at build time. See
 * {@code io.github.threehats.portal.capability.generated.GeneratedCapabilities}.
 *
 * @param id             the OpenAPI {@code operationId}, unique across the spec
 * @param method         upper-case HTTP method
 * @param pathTemplate   relay path with {@code {name}} placeholders intact
 * @param tag            the single OpenAPI tag, which is the domain taxonomy
 * @param summary        one-line human description
 * @param params         every input, in spec order: path, query, header, then body
 * @param binaryResponse true when the response body is bytes, not JSON
 * @param scope          the API-key scope the relay demands, or null when none
 *                       could be derived
 */
public record Capability(
        String id,
        String method,
        String pathTemplate,
        String tag,
        String summary,
        List<ParamSpec> params,
        boolean binaryResponse,
        String scope) {

    /**
     * The inputs a form must collect, with each name only once.
     *
     * <p>The relay accepts most inputs in the query string and in the body, so the document
     * lists them twice. A form must ask once. This keeps the placement the executor prefers:
     * the body for a method that carries one, the query string otherwise.
     */
    public List<ParamSpec> distinctParams() {
        boolean hasBody = !"GET".equals(method) && !"DELETE".equals(method);
        In preferred = hasBody ? In.BODY : In.QUERY;
        Map<String, ParamSpec> byName = new LinkedHashMap<>();
        for (ParamSpec p : params) {
            if (p.in() == In.PATH || p.in() == In.HEADER) {
                byName.put(p.name(), p);
                continue;
            }
            ParamSpec seen = byName.get(p.name());
            if (seen == null || (seen.in() != In.PATH && seen.in() != In.HEADER && p.in() == preferred)) {
                byName.put(p.name(), p);
            }
        }
        return List.copyOf(byName.values());
    }

    public Capability {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(pathTemplate, "pathTemplate");
        tag = tag == null ? "" : tag;
        summary = summary == null ? "" : summary;
        params = params == null ? List.of() : List.copyOf(params);
    }

    /** True when the relay gates this operation behind a scope we know about. */
    public boolean hasScope() {
        return scope != null && !scope.isEmpty();
    }

    /** The parameters that travel in the given position. */
    public List<ParamSpec> paramsIn(In position) {
        return params.stream().filter(p -> p.in() == position).toList();
    }

    /** The parameters the relay rejects the call without. */
    public List<ParamSpec> requiredParams() {
        return params.stream().filter(ParamSpec::required).toList();
    }

    /** Looks up one parameter by wire name. */
    public ParamSpec param(String name) {
        return params.stream().filter(p -> p.name().equals(name)).findFirst().orElse(null);
    }

    /** A stable, readable identifier for logs and drift messages. */
    public String signature() {
        return method + " " + pathTemplate;
    }
}
