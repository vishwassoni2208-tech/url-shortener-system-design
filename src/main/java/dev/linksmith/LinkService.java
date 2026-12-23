package dev.linksmith;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class LinkService {
    static final String CODE = "[A-Za-z0-9_-]{3,32}";
    private static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final Set<String> RESERVED = Set.of("api", "fonts", "error", "actuator", "assets", "admin");
    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate db;
    private final DestinationPolicy policy;
    private final Cache<String, Link> hot;

    record Link(String code, String destination, Instant expiresAt) {
        boolean expired() {
            return expiresAt != null && !Instant.now().isBefore(expiresAt);
        }
    }
    static final class Taken extends RuntimeException {}
    static final class Busy extends RuntimeException {}

    LinkService(JdbcTemplate db, DestinationPolicy policy, MeterRegistry meters) {
        this.db = db;
        this.policy = policy;
        hot = Caffeine.newBuilder().maximumWeight(16 * 1024 * 1024)
                .weigher((String key, Link value) -> 200 + 2 * (key.length() + value.destination.length()))
                .expireAfterWrite(Duration.ofMinutes(15)).recordStats().build();
        CaffeineCacheMetrics.monitor(meters, hot, "redirects");
    }

    Link create(String url, String alias, Integer days) {
        String destination = policy.validate(url);
        boolean custom = alias != null && !alias.isBlank();
        if (custom && (!alias.matches(CODE) || RESERVED.contains(alias.toLowerCase(Locale.ROOT)))) {
            throw new IllegalArgumentException("Pick another alias with 3–32 letters, numbers, underscores or hyphens.");
        }
        if (days != null && !Set.of(1, 7, 30).contains(days)) {
            throw new IllegalArgumentException("Choose 1, 7 or 30 days, or leave expiry unset.");
        }
        Instant expiry = days == null ? null : Instant.now().truncatedTo(ChronoUnit.MILLIS).plus(days, ChronoUnit.DAYS);
        for (int attempt = 0; attempt < 5; attempt++) {
            String code = custom ? alias : randomCode();
            // The unique index arbitrates concurrent writers across all instances.
            int count = db.update("""
                    INSERT INTO links(code,destination,expires_at) VALUES (?,?,?)
                    ON CONFLICT (code) DO NOTHING
                    """, code, destination, expiry == null ? null : Timestamp.from(expiry));
            if (count == 1) {
                Link link = new Link(code, destination, expiry);
                hot.put(code, link); // JDBC autocommit has completed.
                return link;
            }
            if (custom) throw new Taken();
        }
        throw new Busy();
    }

    Optional<Link> lookup(String code) {
        Link link = hot.get(code, key -> db.query("""
                SELECT destination, expires_at FROM links WHERE code = ?
                AND (expires_at IS NULL OR expires_at > current_timestamp)
                """, rs -> {
            if (!rs.next()) return null;
            Timestamp end = rs.getTimestamp(2);
            return new Link(key, rs.getString(1), end == null ? null : end.toInstant());
        }, key));
        if (link == null) return Optional.empty();
        if (link.expired()) {
            hot.invalidate(code);
            return Optional.empty();
        }
        return Optional.of(link);
    }

    private String randomCode() {
        StringBuilder out = new StringBuilder(8);
        for (int i = 0; i < 8; i++) out.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return out.toString();
    }
}
