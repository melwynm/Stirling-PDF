package stirling.software.SPDF.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;

/** The one-way form in which signing-link tokens are stored and compared. */
final class SigningTokenHasher {

    private SigningTokenHasher() {}

    static String hash(String token) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    /** Re-encodes a hexadecimal SHA-256 digest; any other value is returned unchanged. */
    static String fromLegacyHex(String storedHash) {
        if (storedHash == null || !storedHash.matches("[0-9a-f]{64}")) {
            return storedHash;
        }
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(HexFormat.of().parseHex(storedHash));
    }

    static boolean matches(String storedHash, String candidate) {
        return MessageDigest.isEqual(
                storedHash.getBytes(StandardCharsets.US_ASCII),
                hash(candidate).getBytes(StandardCharsets.US_ASCII));
    }
}
