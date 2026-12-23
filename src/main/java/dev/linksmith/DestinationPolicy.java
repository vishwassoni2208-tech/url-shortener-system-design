package dev.linksmith;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class DestinationPolicy {
    private static final Set<String> RESERVED = Set.of("localhost","local","internal","lan","home","invalid","test","arpa","onion");
    private final Set<String> allowed;
    private final String ownHost;

    DestinationPolicy(@Value("${links.origin}") String origin, @Value("${links.allowed-hosts}") String hosts) {
        ownHost = URI.create(origin).getHost();
        allowed = Arrays.stream(hosts.split(",")).map(String::strip).filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
    }

    // No DNS resolution, metadata requests or server-side previews of untrusted links.
    String validate(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 2048) throw invalid();
        URI uri;
        try {
            uri = URI.create(raw.strip());
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() != -1
                || !uri.getHost().equalsIgnoreCase(uri.getRawAuthority())) throw invalid();
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) throw invalid();
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String suffix = host.substring(host.lastIndexOf('.') + 1);
        if (!host.contains(".") || host.length() > 253 || !suffix.matches("[a-z]{2,63}|xn--[a-z0-9-]{2,59}")
                || RESERVED.contains(suffix) || host.equalsIgnoreCase(ownHost)
                || Arrays.stream(host.split("[.]")).anyMatch(label -> label.length() > 63)) throw invalid();
        if (!allowed.isEmpty() && !allowed.contains(host)) {
            throw new IllegalArgumentException("This destination is outside the approved domain list.");
        }
        String url = scheme + uri.toASCIIString().substring(scheme.length());
        if (url.length() > 2048) throw invalid();
        return url;
    }

    private IllegalArgumentException invalid() {
        return new IllegalArgumentException("Use a public http:// or https:// URL without credentials or a custom port.");
    }
}
