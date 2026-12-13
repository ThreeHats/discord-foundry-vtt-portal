package io.github.threehats.portal.relay;

import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.relay.RelayUrlPolicy.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RelayUrlPolicyTest {

    /** Literals parse with no lookup. Fixed names stand in for DNS. */
    private static InetAddress[] resolve(String host) throws UnknownHostException {
        return switch (host) {
            case "relay.example.com", "relay.local", "allowed.example.com" ->
                new InetAddress[] { InetAddress.getByName("203.0.113.7") };
            case "relay", "foo.lan" -> new InetAddress[] { InetAddress.getByName("172.18.0.5") };
            case "split.example.com" -> new InetAddress[] { InetAddress.getByName("192.168.1.20") };
            case "metadata.example.com" -> new InetAddress[] {
                InetAddress.getByName("203.0.113.8"), InetAddress.getByName("169.254.169.254") };
            case "missing.example.com" -> throw new UnknownHostException(host);
            default -> InetAddress.getAllByName(host);
        };
    }

    private static RelayUrlPolicy.Result check(String url) {
        return RelayUrlPolicy.check(url, Set.of("allowed.example.com"), RelayUrlPolicyTest::resolve);
    }

    @ParameterizedTest
    @CsvSource({
        "localhost:3010,                         http://localhost:3010",
        "192.168.1.5:3010,                       http://192.168.1.5:3010",
        "relay:3010,                             http://relay:3010",
        "relay.example.com:3010,                 https://relay.example.com:3010",
        "relay.example.com/,                     https://relay.example.com",
        "split.example.com:3010,                 http://split.example.com:3010",
        "https://relay.example.com/,             https://relay.example.com",
        "HTTPS://relay.example.com/base,         HTTPS://relay.example.com/base",
        "https://203.0.113.9:8443,               https://203.0.113.9:8443",
        "http://localhost:3010,                  http://localhost:3010",
        "http://127.0.0.2,                       http://127.0.0.2",
        "http://[::1]:3010,                      http://[::1]:3010",
        "http://10.1.2.3,                        http://10.1.2.3",
        "http://172.16.0.1,                      http://172.16.0.1",
        "http://[fd12::1],                       http://[fd12::1]",
        "http://100.64.0.3,                      http://100.64.0.3",
        "http://foo.lan,                         http://foo.lan",
        "http://relay.local:3010,                http://relay.local:3010",
        "http://allowed.example.com,             http://allowed.example.com",
        "http://100.100.100.201,                 http://100.100.100.201",
        "https://[2002:cb00:7109::1],            https://[2002:cb00:7109::1]",
        "https://[64:ff9b::cb00:7109],           https://[64:ff9b::cb00:7109]",
        "https://[2001:db8::a9fe:a9fe],          https://[2001:db8::a9fe:a9fe]",
    })
    void allowedUrlIsCompleted(String url, String expected) {
        RelayUrlPolicy.Result result = check(url);
        assertEquals(Kind.OK, result.kind(), url + ": " + result.logReason());
        assertEquals(Optional.of(expected), result.normalizedUrl());
    }

    @ParameterizedTest
    @CsvSource({
        "http://relay.example.com,               PLAIN_HTTP_PUBLIC",
        "http://203.0.113.9,                     PLAIN_HTTP_PUBLIC",
        "http://100.128.0.1,                     PLAIN_HTTP_PUBLIC",
        "http://[2001:db8::1],                   PLAIN_HTTP_PUBLIC",
        "http://169.254.169.254,                 BLOCKED",
        "https://169.254.169.254,                BLOCKED",
        "169.254.169.254,                        BLOCKED",
        "https://[fe80::1],                      BLOCKED",
        "http://[fd00:ec2::254],                 BLOCKED",
        "https://[::ffff:169.254.169.254],       BLOCKED",
        "https://metadata.example.com,           BLOCKED",
        "http://100.100.100.200,                 BLOCKED",
        "https://100.100.100.200,                BLOCKED",
        "https://[64:ff9b::a9fe:a9fe],           BLOCKED",
        "https://[64:ff9b::6464:64c8],           BLOCKED",
        "https://[2002:a9fe:a9fe::1],            BLOCKED",
        "https://[2002:6464:64c8::1],            BLOCKED",
        "https://[::169.254.169.254],            BLOCKED",
        "https://[::100.100.100.200],            BLOCKED",
        "https://missing.example.com,            HOST_NOT_FOUND",
        "ftp://relay.example.com,                NO_SCHEME_UNKNOWN_HOST",
        "https://,                               NO_SCHEME_UNKNOWN_HOST",
        "relay example,                          NO_SCHEME_UNKNOWN_HOST",
    })
    void refusedUrlHasItsKind(String url, Kind expected) {
        RelayUrlPolicy.Result result = check(url);
        assertEquals(expected, result.kind(), url);
        assertTrue(result.normalizedUrl().isEmpty(), url);
        assertTrue(result.logReason() != null && !result.logReason().isBlank(), url);
    }

    @Test
    void emptyUrlFails() {
        assertEquals(Kind.NO_SCHEME_UNKNOWN_HOST, check("  ").kind());
        assertEquals(Kind.NO_SCHEME_UNKNOWN_HOST, check(null).kind());
    }

    @Test
    void allowlistDefaultsToTheHostOfTheDefaultRelayUrl() {
        RelayUrlPolicy policy = policy(Optional.empty(), "http://relay:3010");
        assertEquals(Set.of("relay"), policy.httpHosts());
    }

    @Test
    void anHttpsDefaultRelayUrlGivesItsHostNoPlainHttp() {
        RelayUrlPolicy policy = policy(Optional.empty(), "https://foundryrestapi.com");
        assertEquals(Set.of(), policy.httpHosts());
    }

    @Test
    void configuredAllowlistReplacesTheDefault() {
        RelayUrlPolicy policy = policy(Optional.of(List.of(" Relay.Example.Com ", "[2001:db8::1]", "")), "http://relay:3010");
        assertEquals(Set.of("relay.example.com", "2001:db8::1"), policy.httpHosts());
        assertEquals(Kind.OK, policy.check("http://relay.example.com:3010").kind());
        assertEquals(Kind.OK, policy.check("http://[2001:db8::1]:3010").kind());
        assertEquals(Optional.of("http://relay.example.com"), policy.check("relay.example.com").normalizedUrl());
        assertEquals(Kind.PLAIN_HTTP_PUBLIC, policy.check("http://203.0.113.9").kind());
    }

    private static RelayUrlPolicy policy(Optional<List<String>> allowlist, String defaultUrl) {
        BotConfig config = mock(BotConfig.class);
        when(config.relayUrlAllowlist()).thenReturn(allowlist);
        when(config.defaultRelayUrl()).thenReturn(defaultUrl);
        RelayUrlPolicy policy = new RelayUrlPolicy();
        policy.config = config;
        policy.resolver = RelayUrlPolicyTest::resolve;
        return policy;
    }
}
