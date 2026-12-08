package com.fsp.core.backoffice;

import com.fsp.core.common.ActorContextFilter;
import com.fsp.core.common.FspOperationInterceptor;
import com.fsp.core.idempotency.IdempotencyFilter;
import com.fsp.core.idempotency.IdempotencyRecordRepository;
import com.fsp.core.plane.PlaneProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;

/**
 * Admission for the Back Office: the same kernel chain as core (internal credential → actor →
 * idempotency → catalog permission), with core's PDP answering every permission question.
 * Act-as is never honoured here (ADR-0001 §5.1): a request carrying a session is refused outright.
 */
@Slf4j
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(BackOfficeProperties.class)
public class BackOfficeConfig implements WebMvcConfigurer {

    private final RemotePdp pdp;

    public BackOfficeConfig(BackOfficeProperties props, PlaneProperties plane) {
        this.pdp = RemotePdp.from(props, plane);
    }

    @Bean
    public RemotePdp remotePdp() {
        return pdp;
    }

    @Bean
    public tools.jackson.databind.ObjectMapper fspObjectMapper() {
        return new tools.jackson.databind.ObjectMapper();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new FspOperationInterceptor(pdp)).addPathPatterns("/v1/**").order(10);
    }

    /** Admission is the internal credential + identity headers (ActorContextFilter), as in core. */
    @Bean
    public SecurityFilterChain backOfficeSecurityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(csrf -> csrf.disable())
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
            .httpBasic(h -> h.disable())
            .formLogin(f -> f.disable())
            .logout(l -> l.disable());
        return http.build();
    }

    /** #21 Phase 3.5: refuse to start in the wrong plane (build marker, DB role, credentials). */
    @Bean
    public com.fsp.core.plane.PlaneGuardHook planeGuard(com.fsp.core.plane.PlaneProperties plane,
            org.springframework.jdbc.core.JdbcTemplate jdbc, BackOfficeProperties props) {
        return new com.fsp.core.plane.PlaneGuardHook(plane, jdbc, props.getSecurity().getInternalCredential());
    }

    @Bean
    public FilterRegistrationBean<ActorContextFilter> actorContextFilter(BackOfficeProperties props, PlaneProperties plane) {
        FilterRegistrationBean<ActorContextFilter> reg = new FilterRegistrationBean<>(
            new ActorContextFilter(props.getSecurity().getInternalCredential(), pdp, plane.inboundCredential()));
        reg.addUrlPatterns("/v1/*", "/internal/*");
        reg.setOrder(1);
        reg.setName("fsp-actor-context-filter");
        return reg;
    }

    @Bean
    public FilterRegistrationBean<IdempotencyFilter> idempotencyFilter(IdempotencyRecordRepository repository) {
        FilterRegistrationBean<IdempotencyFilter> reg = new FilterRegistrationBean<>(new IdempotencyFilter(repository));
        reg.addUrlPatterns("/v1/*");
        reg.setOrder(2);
        reg.setName("fsp-idempotency-filter");
        return reg;
    }

    @Bean
    public FilterRegistrationBean<OncePerRequestFilter> actAsRefusal() {
        FilterRegistrationBean<OncePerRequestFilter> reg = new FilterRegistrationBean<>(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                String actAs = req.getHeader("X-Act-As");
                if (actAs != null && !actAs.isBlank()) {
                    log.warn("act_as_refused path={}", req.getRequestURI());
                    res.setStatus(403);
                    res.setContentType("application/json");
                    res.getWriter().write("{\"code\":\"ACT_AS_NOT_HONOURED\",\"detail\":\"The Back Office does not accept act-as sessions\"}");
                    return;
                }
                chain.doFilter(req, res);
            }
        });
        reg.addUrlPatterns("/v1/*");
        reg.setOrder(3);
        reg.setName("fsp-act-as-refusal");
        return reg;
    }
}
