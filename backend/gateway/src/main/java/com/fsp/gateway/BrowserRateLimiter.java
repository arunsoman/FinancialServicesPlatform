package com.fsp.gateway;

import com.fsp.shared.KeyLocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-client (browser) request rate limiter enforced at the gateway edge.
 *
 * <p>FAPI 2.0 note: the FAPI 2.0 Security Profile does NOT prescribe a minimum
 * spacing between browser requests. What FAPI 2.0 / RFC 9449 requires is
 * replay prevention of individual DPoP proofs via the {@code jti} claim
 * (validated in {@link ForwardFilterConfig.ForwardFilter#validateDPoPProofInternal})
 * and single-use authorization codes. Rate limiting rapid-fire browser requests is
 * <b>defense-in-depth</b> (PSD2 Art. 95 security measures; DORA ICT risk
 * management): it protects token validation and authorization decisions from
 * burst abuse, not a normative FAPI 2.0 spacing rule.
 *
 * <p>Each client is keyed by a hash of its session cookie (when present — the
 * browser only ever holds the BFF session cookie, tokens never enter the browser)
 * falling back to the client IP. Raw cookie/IP are never logged or stored.
 * In-memory per node (single gateway node in the demo topology); a cluster
 * deployment swaps the map for a shared store (see {@code com.fsp.idp.LoginThrottle}).
 *
 * <p>Thread-safety: each bucket's check/trim/append uses one fair striped lock;
 * no external I/O occurs while updating the sliding window.
 */
@Component
public class BrowserRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(BrowserRateLimiter.class);

    private final Clock clock;
    private final boolean enabled;
    private final int maxRequests;
    private final Duration window;
    private final KeyLocks locks = new KeyLocks(128);
    /** clientKeyHash (SHA-256 b64 of cookie/IP) → timestamps of recent requests. */
    private final ConcurrentHashMap<String, ArrayDeque<Instant>> byClient =
            new ConcurrentHashMap<>();

    public BrowserRateLimiter(Clock clock, GatewayProperties props) {
        this.clock = clock;
        GatewayProperties.RateLimit rl = props.getRateLimit();
        this.enabled = rl.enabled();
        this.maxRequests = rl.maxRequests();
        this.window = rl.window();
    }

    /** Result of a rate-limit check. */
    public record Verdict(boolean allowed, Duration retryAfter) {}

    /**
     * Check and record one request for {@code clientKeyHash}.
     *
     * @return a verdict; {@code allowed=false} with a {@link Duration#isNegative non-negative}
     *         {@code retryAfter} when the client is over its window.
     */
    public Verdict check(String clientKeyHash) {
        if (!enabled) {
            return new Verdict(true, null);
        }
        Instant now = clock.instant();
        Instant cutoff = now.minus(window);
        return locks.withLock("browser-rate-limit", clientKeyHash, () -> {
            ArrayDeque<Instant> requests = byClient.computeIfAbsent(clientKeyHash, key -> new ArrayDeque<>());
            trimExpired(requests, cutoff);
            if (requests.size() >= maxRequests) {
                Instant oldest = requests.peekFirst();
                Duration retryAfter = oldest == null
                    ? Duration.ofMillis(1)
                    : Duration.between(now, oldest.plus(window));
                if (retryAfter.isNegative() || retryAfter.isZero()) retryAfter = Duration.ofMillis(1);
                Verdict verdict = new Verdict(false, retryAfter);
                log.warn("gateway_rate_limited clientHashed={} maxRequests={} windowMs={} retryAfterMs={}",
                    Integer.toHexString(clientKeyHash.hashCode()), maxRequests, window.toMillis(),
                    verdict.retryAfter().toMillis());
                return verdict;
            }
            requests.addLast(now);
            return new Verdict(true, null);
        });
    }

    /** Drop idle client buckets so the map cannot grow unboundedly. */
    @Scheduled(fixedDelay = 60_000)
    void prune() {
        Instant cutoff = clock.instant().minus(window);
        for (String clientKey : byClient.keySet()) {
            locks.withLock("browser-rate-limit", clientKey, () -> {
                ArrayDeque<Instant> requests = byClient.get(clientKey);
                if (requests == null) return;
                trimExpired(requests, cutoff);
                if (requests.isEmpty()) byClient.remove(clientKey, requests);
            });
        }
    }

    private static void trimExpired(ArrayDeque<Instant> requests, Instant cutoff) {
        while (!requests.isEmpty() && requests.peekFirst().isBefore(cutoff)) requests.removeFirst();
    }
}
