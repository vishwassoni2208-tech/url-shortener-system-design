package dev.linksmith;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class RequestGuard extends OncePerRequestFilter {
    private final Cache<String, AtomicInteger> buckets = Caffeine.newBuilder()
            .maximumSize(20_000).expireAfterWrite(Duration.ofMinutes(1)).build();
    private final boolean trustProxy;
    private final int limit;

    RequestGuard(@Value("${links.trust-proxy}") boolean trustProxy, @Value("${links.max-writes}") int limit) {
        this.trustProxy = trustProxy;
        this.limit = limit;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        res.setHeader("Content-Security-Policy", "default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        res.setHeader("Cache-Control", "no-store");
        boolean post = "POST".equals(req.getMethod());
        if (post && (req.getContentLengthLong() < 0 || req.getContentLengthLong() > 12288)) {
            reject(res, 413, "Send a JSON body of at most 12 KB with a known length.");
            return;
        }
        if (post || req.getRequestURI().endsWith("/qr")) {
            String address = req.getRemoteAddr();
            // The private Compose gateway replaces this header. Do not trust arbitrary forwarding chains.
            if (trustProxy && req.getHeader("X-Real-IP") != null) address = req.getHeader("X-Real-IP");
            int n = buckets.get((post ? "write:" : "qr:") + address, k -> new AtomicInteger()).incrementAndGet();
            if (n > limit) {
                res.setHeader("Retry-After", "60");
                reject(res, 429, "Too many requests. Please try again in a minute.");
                return;
            }
        }
        chain.doFilter(req, res);
    }

    private void reject(HttpServletResponse res, int status, String message) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        res.getWriter().write("{\"message\":\"" + message + "\"}");
    }
}
