package io.github.threehats.portal.relay;

import io.github.threehats.portal.config.BotConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import okhttp3.HttpUrl;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides which relay URLs a server admin can connect to, and completes a URL that has no scheme.
 *
 * <p>Plain http works for a local host: a loopback address, an RFC 1918 address, an IPv6 ULA, a
 * Tailscale address ({@code 100.64.0.0/10}), a dotless name, a name that ends in {@code .local},
 * {@code .lan}, {@code .internal} or {@code .home.arpa}, a name that resolves only to such
 * addresses, and the hosts of {@code BOT_RELAY_URL_ALLOWLIST} (default: the host of
 * {@code RELAY_URL}, if that URL uses plain http). Every other host needs https. A URL with no scheme gets {@code http://} for
 * a local host and {@code https://} for every other host. A link-local address, the EC2 IPv6
 * metadata address and the Alibaba Cloud metadata address ({@code 100.100.100.200}) always fail,
 * also through a host name. So does an IPv6 address that holds one of them as an IPv4 address:
 * NAT64 ({@code 64:ff9b::/96}), 6to4 ({@code 2002::/16}) and IPv4-compatible ({@code ::a.b.c.d}).
 *
 * <p>The check resolves the host once, and OkHttp resolves it again for each call. Thus a host
 * that changes its address between the two can pass the check. A self-hosted bot accepts this.
 */
@ApplicationScoped
public class RelayUrlPolicy {

    /** Resolves a host name or an address literal to its addresses. */
    @FunctionalInterface
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /** The kinds of answer. Each refusal kind has its own text for the admin. */
    public enum Kind { OK, NO_SCHEME_UNKNOWN_HOST, PLAIN_HTTP_PUBLIC, HOST_NOT_FOUND, BLOCKED }

    /**
     * The answer of {@link #check}.
     *
     * @param normalizedUrl the URL with a scheme and no trailing slash, present only for {@link Kind#OK}
     * @param logReason     why the bot refuses the URL, only for the log; null for {@link Kind#OK}
     */
    public record Result(Optional<String> normalizedUrl, Kind kind, String logReason) {
        static Result ok(String url) {
            return new Result(Optional.of(url), Kind.OK, null);
        }

        static Result refused(Kind kind, String logReason) {
            return new Result(Optional.empty(), kind, logReason);
        }
    }

    private static final InetAddress EC2_METADATA_V6 = literal("fd00:ec2::254");
    private static final InetAddress ALIBABA_METADATA = literal("100.100.100.200");
    private static final List<String> LOCAL_SUFFIXES = List.of(".local", ".lan", ".internal", ".home.arpa");

    @Inject
    BotConfig config;

    Resolver resolver = InetAddress::getAllByName;

    public Result check(String url) {
        return check(url, httpHosts(), resolver);
    }

    Set<String> httpHosts() {
        List<String> configured = config.relayUrlAllowlist().orElse(List.of());
        if (!configured.isEmpty()) {
            return configured.stream()
                .map(RelayUrlPolicy::normalizeHost)
                .filter(h -> !h.isEmpty())
                .collect(Collectors.toSet());
        }
        // An https default, such as the public relay, gives its host no plain http.
        HttpUrl defaultUrl = HttpUrl.parse(config.defaultRelayUrl().strip());
        return defaultUrl == null || defaultUrl.isHttps() ? Set.of() : Set.of(defaultUrl.host());
    }

    static Result check(String url, Set<String> httpHosts, Resolver resolver) {
        if (url == null || url.isBlank()) return Result.refused(Kind.NO_SCHEME_UNKNOWN_HOST, "the URL is empty");
        String text = url.strip();
        boolean bare = !text.contains("://");
        while (text.endsWith("/")) text = text.substring(0, text.length() - 1);
        HttpUrl parsed = HttpUrl.parse(bare ? "http://" + text : text);
        if (parsed == null) {
            return Result.refused(Kind.NO_SCHEME_UNKNOWN_HOST, "the URL does not parse as an http or https URL");
        }
        String host = parsed.host();

        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            return Result.refused(Kind.HOST_NOT_FOUND, "host " + host + " does not resolve");
        }
        for (InetAddress address : addresses) {
            if (isBlocked(address)) {
                return Result.refused(Kind.BLOCKED,
                    "host " + host + " resolves to the blocked address " + address.getHostAddress());
            }
        }

        boolean local = httpHosts.contains(host) || isLocalName(host)
            || (addresses.length > 0 && Arrays.stream(addresses).allMatch(RelayUrlPolicy::isLocalAddress));
        if (bare) return Result.ok((local ? "http://" : "https://") + text);
        if (!parsed.isHttps() && !local) {
            return Result.refused(Kind.PLAIN_HTTP_PUBLIC, "plain http to the public host " + host);
        }
        return Result.ok(text);
    }

    static boolean isBlocked(InetAddress address) {
        if (address.isLinkLocalAddress() || EC2_METADATA_V6.equals(address) || ALIBABA_METADATA.equals(address)) {
            return true;
        }
        InetAddress embedded = embeddedIpv4(address);
        return embedded != null && isBlocked(embedded);
    }

    /**
     * The IPv4 address that a gateway makes from an IPv6 address: the last four bytes of NAT64
     * {@code 64:ff9b::/96} and of IPv4-compatible {@code ::a.b.c.d}, and bytes 2 to 5 of 6to4
     * {@code 2002::/16}. Null for every other address.
     */
    static InetAddress embeddedIpv4(InetAddress address) {
        if (!(address instanceof Inet6Address)) return null;
        byte[] b = address.getAddress();
        int offset;
        if (b[0] == 0x20 && b[1] == 0x02) {
            offset = 2;
        } else if (b[0] == 0 && b[1] == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b && zero(b, 4, 12)) {
            offset = 12;
        } else if (zero(b, 0, 12)) {
            offset = 12;
        } else {
            return null;
        }
        try {
            return InetAddress.getByAddress(Arrays.copyOfRange(b, offset, offset + 4));
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean zero(byte[] bytes, int from, int to) {
        for (int i = from; i < to; i++) {
            if (bytes[i] != 0) return false;
        }
        return true;
    }

    /** A dotless name or a name with a local suffix. An address literal is not a name. */
    static boolean isLocalName(String host) {
        if (host.contains(":")) return false;
        if (!host.contains(".")) return true;
        return LOCAL_SUFFIXES.stream().anyMatch(host::endsWith);
    }

    /** Loopback, RFC 1918, Tailscale {@code 100.64.0.0/10} or IPv6 ULA {@code fc00::/7}. */
    static boolean isLocalAddress(InetAddress address) {
        if (address.isLoopbackAddress()) return true;
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            return address.isSiteLocalAddress() || ((b[0] & 0xff) == 100 && (b[1] & 0xc0) == 0x40);
        }
        return address instanceof Inet6Address && (b[0] & 0xfe) == 0xfc;
    }

    private static String normalizeHost(String host) {
        String h = host.strip().toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        return h;
    }

    private static InetAddress literal(String address) {
        try {
            return InetAddress.getByName(address);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
