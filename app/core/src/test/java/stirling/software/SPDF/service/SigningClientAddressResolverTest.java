package stirling.software.SPDF.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

import stirling.software.common.model.ApplicationProperties;

class SigningClientAddressResolverTest {

    private final ApplicationProperties properties = new ApplicationProperties();
    private final SigningClientAddressResolver resolver =
            new SigningClientAddressResolver(properties);

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                // A client connected directly cannot name another address.
                "203.0.113.9 | 198.51.100.1 | 203.0.113.9",
                // Behind a proxy, the address the proxy saw wins over what the client claimed.
                "10.0.0.2 | 198.51.100.1, 203.0.113.9 | 203.0.113.9",
                "10.0.0.2 | 203.0.113.9, 172.17.0.1 | 203.0.113.9",
                "::1 | 2001:db8::9 | 2001:db8:0:0:0:0:0:9",
                "10.0.0.2 | evil.example | 10.0.0.2",
                "10.0.0.2 | | 10.0.0.2"
            })
    void believesForwardedAddressesOnlyFromTrustedProxies(
            String connection, String forwardedFor, String expected) {
        assertEquals(expected, resolver.resolve(request(connection, forwardedFor)));
    }

    @Test
    void usesTheConfiguredProxiesAndIgnoresInvalidEntries() {
        properties
                .getSecurity()
                .getSigning()
                .setTrustedProxies(List.of("proxy.internal", "10.0.0.0/99", "203.0.113.7"));

        assertEquals("198.51.100.1", resolver.resolve(request("203.0.113.7", "198.51.100.1")));
        assertEquals("10.0.0.2", resolver.resolve(request("10.0.0.2", "198.51.100.1")));
    }

    private MockHttpServletRequest request(String connection, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(connection);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }
}
