package com.fsp.manufacturermanagement;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

@Component
public class ManufacturerInternalSecurityFilter extends OncePerRequestFilter {

    private final String expectedCredential;

    public ManufacturerInternalSecurityFilter(@Value("${fsp.internal-credential:}") String expectedCredential) {
        this.expectedCredential = expectedCredential;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!request.getRequestURI().startsWith("/internal/")) {
            chain.doFilter(request, response);
            return;
        }

        String supplied = request.getHeader("X-FSP-Internal-Credential");
        if (expectedCredential == null || expectedCredential.isBlank() || supplied == null
            || !MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8),
                expectedCredential.getBytes(StandardCharsets.UTF_8))) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "INTERNAL_CREDENTIAL_INVALID");
            return;
        }

        try {
            UUID personId = UUID.fromString(required(request, "X-FSP-User-Id"));
            UUID tenantId = UUID.fromString(required(request, "X-FSP-Tenant-Id"));
            String username = required(request, "X-FSP-Username");
            String clientId = required(request, "X-FSP-Client-Id");
            String correlationId = required(request, "X-Correlation-Id");
            request.setAttribute("manufacturer.actor", new ManufacturerUboService.VerifiedActor(
                personId, tenantId, username, clientId));
            request.setAttribute("manufacturer.correlation", correlationId);
        } catch (IllegalArgumentException e) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "INTERNAL_IDENTITY_INVALID");
            return;
        }
        chain.doFilter(request, response);
    }

    private static String required(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("required header missing");
        return value;
    }

    private static void reject(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\",\"detail\":\"Internal identity required\"}");
    }
}