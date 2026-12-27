package stirling.software.SPDF.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CleanUrlInterceptorTest {

    private final CleanUrlInterceptor interceptor = new CleanUrlInterceptor();

    @ParameterizedTest
    @CsvSource({"/login,expired=true&from=%2Fsign%3Fpage%3D2", "/invite,token=abc"})
    void loginAndInviteLinksKeepTheirParameters(String uri, String query) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setQueryString(query);

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
    }

    @Test
    void redirectNamesTheContextPathOnce() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pdf/login");
        request.setContextPath("/pdf");
        request.setQueryString("from=%2Fsign&unknown=1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, new Object()));
        assertEquals("/pdf/login?from=%2Fsign", response.getRedirectedUrl());
    }
}
