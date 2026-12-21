package stirling.software.SPDF.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class MetricsFilterTest {

    @ParameterizedTest
    @CsvSource({
        "/api/v1/security/e-sign/recipients/secret-token/sign,"
                + "/api/v1/security/e-sign/recipients/{token}/sign",
        "/api/v1/security/e-sign/recipients/secret-token,"
                + "/api/v1/security/e-sign/recipients/{token}",
        "/pdf/sign-request/secret-token,/pdf/sign-request/{token}",
        "/api/v1/general/merge-pdfs,/api/v1/general/merge-pdfs"
    })
    void recordsRequestsWithoutSigningTokens(String uri, String recorded) throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        new MetricsFilter(registry)
                .doFilter(
                        new MockHttpServletRequest("POST", uri),
                        new MockHttpServletResponse(),
                        new MockFilterChain());

        assertEquals(recorded, registry.get("http.requests").counter().getId().getTag("uri"));
    }
}
