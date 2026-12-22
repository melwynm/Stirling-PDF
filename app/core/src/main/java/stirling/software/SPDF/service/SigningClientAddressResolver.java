package stirling.software.SPDF.service;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.eclipse.jetty.ee11.servlet.ServletContextRequest;
import org.eclipse.jetty.server.Request;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import stirling.software.common.model.ApplicationProperties;

/**
 * Finds the client address recorded as signing evidence.
 *
 * <p>Anyone can send an {@code X-Forwarded-For} header, and the server's own forwarded-header
 * support believes all of them. This class starts from the address that opened the connection and
 * follows the header only through proxies the operator trusts.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SigningClientAddressResolver {

    private final ApplicationProperties applicationProperties;

    public String resolve(HttpServletRequest request) {
        String client = connectionAddress(request);
        List<String> hops = new ArrayList<>();
        for (String header : Collections.list(request.getHeaders("X-Forwarded-For"))) {
            hops.addAll(List.of(StringUtils.tokenizeToStringArray(header, ",")));
        }
        // Each proxy appends the address it saw, so walk back from the nearest one.
        for (String hop : hops.reversed()) {
            if (!isTrustedProxy(client)) {
                return client;
            }
            InetAddress address = parse(hop);
            if (address == null) {
                return client;
            }
            client = address.getHostAddress();
        }
        return client;
    }

    private String connectionAddress(HttpServletRequest request) {
        ServletRequest current = request;
        while (current instanceof ServletRequestWrapper wrapper) {
            current = wrapper.getRequest();
        }
        if (current instanceof org.eclipse.jetty.ee11.servlet.ServletApiRequest) {
            // Unwrapping removes the address substituted by Jetty's forwarded-header support.
            Request connection =
                    Request.unWrap(ServletContextRequest.getServletContextRequest(current));
            if (connection.getConnectionMetaData().getRemoteSocketAddress()
                            instanceof InetSocketAddress socket
                    && socket.getAddress() != null) {
                return socket.getAddress().getHostAddress();
            }
        }
        return request.getRemoteAddr();
    }

    private boolean isTrustedProxy(String address) {
        InetAddress candidate = parse(address);
        List<String> trusted = applicationProperties.getSecurity().getSigning().getTrustedProxies();
        return candidate != null
                && trusted != null
                && trusted.stream().anyMatch(range -> contains(range, candidate));
    }

    private boolean contains(String range, InetAddress candidate) {
        String[] parts = range.trim().split("/", 2);
        InetAddress network = parse(parts[0]);
        try {
            if (network == null) {
                throw new NumberFormatException("not an IP address");
            }
            byte[] expected = network.getAddress();
            byte[] actual = candidate.getAddress();
            int bits = parts.length == 2 ? Integer.parseInt(parts[1]) : expected.length * 8;
            if (bits < 0 || bits > expected.length * 8) {
                throw new NumberFormatException("prefix length out of range");
            }
            if (expected.length != actual.length) {
                return false;
            }
            for (int bit = 0; bit < bits; bit++) {
                int mask = 0x80 >> (bit % 8);
                if ((expected[bit / 8] & mask) != (actual[bit / 8] & mask)) {
                    return false;
                }
            }
            return true;
        } catch (NumberFormatException e) {
            log.warn("Ignoring invalid security.signing.trustedProxies entry '{}'", range);
            return false;
        }
    }

    /** Parses a literal address and never performs a DNS lookup. */
    private InetAddress parse(String value) {
        String literal = value.trim();
        boolean ipv4 = literal.matches("\\d{1,3}(\\.\\d{1,3}){3}");
        boolean ipv6 = literal.contains(":") && literal.matches("[0-9a-fA-F:.]+(%\\w+)?");
        if (!ipv4 && !ipv6) {
            return null;
        }
        try {
            return InetAddress.getByName(literal);
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
