package stirling.software.common.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RequestUriUtilsTest {

    @ParameterizedTest
    @ValueSource(strings = {"validate-session/abc-123", "upload/abc-123"})
    void phoneScannerCallsNeedNoLogin(String path) {
        assertTrue(RequestUriUtils.isPublicAuthEndpoint("/api/v1/mobile-scanner/" + path, ""));
        assertTrue(
                RequestUriUtils.isPublicAuthEndpoint("/pdf/api/v1/mobile-scanner/" + path, "/pdf"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "create-session/abc",
                "files/abc",
                "download/abc/scan.jpg",
                "session/abc",
                "upload/",
                "upload/abc/../../files/abc",
                "upload/abc;x=1"
            })
    void otherScannerCallsNeedLogin(String path) {
        assertFalse(RequestUriUtils.isPublicAuthEndpoint("/api/v1/mobile-scanner/" + path, ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/mobile-scanner", "/mobile-sign"})
    void phonePagesNeedNoLogin(String page) {
        assertTrue(RequestUriUtils.isStaticResource("", page));
        assertTrue(RequestUriUtils.isStaticResource("/pdf", "/pdf" + page));
    }

    @ParameterizedTest
    @CsvSource({"/pdf,/pdf/a%2Db,/a-b", "'',/a/b,/a/b"})
    void normalizeUriDecodesAndDropsTheContextPath(
            String contextPath, String uri, String expected) {
        assertEquals(expected, RequestUriUtils.normalizeUri(contextPath, uri));
    }

    @ParameterizedTest
    @CsvSource({
        "'',/",
        "'',/sign",
        "'',/sign-request/token-1",
        "'',/invite",
        "'',/invite/token-1",
        "/pdf,/pdf/",
        "/pdf,/pdf/sign"
    })
    void appPagesAreRecognised(String contextPath, String uri) {
        assertTrue(RequestUriUtils.isAppPage(contextPath, uri));
    }

    @ParameterizedTest
    @CsvSource({
        "'',/api/v1/user/admin",
        "'',/%61pi/v1/user/admin",
        "'',/api%2Fv1/user/admin",
        "/pdf,/pdf/api/v1/user/admin",
        "/pdf,/%70df/%61pi/v1/user/admin",
        "'',/files/customer",
        "'',/actuator/env",
        "'',/swagger-ui.html",
        "'',"
    })
    void backendAddressesAreNotAppPages(String contextPath, String uri) {
        assertFalse(RequestUriUtils.isAppPage(contextPath, uri));
    }

    @Test
    void maskSigningTokenHidesOnlyTheToken() {
        assertEquals(
                "/pdf/api/v1/security/e-sign/recipients/{token}/sign",
                RequestUriUtils.maskSigningToken(
                        "/pdf/api/v1/security/e-sign/recipients/s3cret-t0ken/sign"));
        assertEquals(
                "/sign-request/{token}",
                RequestUriUtils.maskSigningToken("/sign-request/s3cret-t0ken"));
        assertEquals(
                "/api/v1/general/rotate-pdf",
                RequestUriUtils.maskSigningToken("/api/v1/general/rotate-pdf"));
        assertNull(RequestUriUtils.maskSigningToken(null));
    }
}
