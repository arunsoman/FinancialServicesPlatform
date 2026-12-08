package com.fsp.idp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Edge discipline for the IdP's own surface (AGENTS.md §4c): internal hops require a
 * credential and a complete trusted identity envelope; other inbound identity headers are ignored.
 */
@Component
@Order(1)
public class IdpCredentialFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(IdpCredentialFilter.class);

    private final IdpProperties props;

    public IdpCredentialFilter(IdpProperties props) {
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        try {
            MDC.put("traceId", UUID.randomUUID().toString());
            String path = request.getRequestURI();
            if (path.startsWith("/idp/policy") || path.startsWith("/idp/internal/")) {
                String credential = request.getHeader("X-FSP-Internal-Credential");
                if (props.getInternalCredential() == null || props.getInternalCredential().isBlank()
                    || credential == null || !constantTimeEquals(credential, props.getInternalCredential())) {
                    reject(response, "INTERNAL_CREDENTIAL_REQUIRED", path);
                    return;
                }
                String userId = request.getHeader("X-FSP-User-Id");
                String tenantId = request.getHeader("X-FSP-Tenant-Id");
                String username = request.getHeader("X-FSP-Username");
                String clientId = request.getHeader("X-FSP-Client-Id");
                String correlationId = request.getHeader("X-Correlation-Id");
                try {
                    UUID.fromString(userId);
                    UUID.fromString(tenantId);
                    if (username == null || username.isBlank() || clientId == null || clientId.isBlank()
                        || correlationId == null || correlationId.isBlank()) throw new IllegalArgumentException();
                } catch (IllegalArgumentException | NullPointerException e) {
                    reject(response, "INTERNAL_IDENTITY_INVALID", path);
                    return;
                }
                MDC.put("userId", userId);
                MDC.put("tenantId", tenantId);
                MDC.put("clientId", clientId);
                MDC.put("traceId", correlationId.split(":", 2)[0]);
            }
            chain.doFilter(request, response);
        } finally {
            MDC.clear();
        }
    }
    /** Constant-time comparison — never leak the secret through response timing. */
    private static boolean constantTimeEquals(String given, String expected) {
        return java.security.MessageDigest.isEqual(
            given.getBytes(java.nio.charset.StandardCharsets.UTF_8),
            expected.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void reject(HttpServletResponse response, String code, String path) throws IOException {
        log.warn("idp_internal_hop_rejected path={} reason={}", path, code);
        response.setStatus(401);
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\",\"detail\":\"Verified internal identity required\",\"status\":401}");
    }
}
