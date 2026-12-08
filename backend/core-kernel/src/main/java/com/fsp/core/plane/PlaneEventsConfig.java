package com.fsp.core.plane;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;

/**
 * Wires the plane-event machinery. Since the split (#21 Phase 3.3) the planes are separate services:
 * events go over HTTP to the other plane's {@code /internal/v1/plane-events}. With no
 * {@code fsp.plane.peer-url} the events stay in the outbox and are retried with back-off — never lost,
 * and the reason is visible in {@code plane_last_error}.
 */
@Configuration
@EnableConfigurationProperties(PlaneProperties.class)
public class PlaneEventsConfig {

    @Bean
    PlaneEventReceiver planeEventReceiver(JdbcTemplate jdbc, PlatformTransactionManager txManager,
                                          PlaneProperties props, List<PlaneEventHandler> handlers) {
        return new PlaneEventReceiver(jdbc, txManager, props.schema(), handlers);
    }

    @Bean
    PlaneEventTransport planeEventTransport(PlaneProperties props) {
        if (!props.peerConfigured()) {
            return (source, batch) -> {
                throw new IllegalStateException("fsp.plane.peer-url is not set: events wait in the outbox");
            };
        }
        return new HttpPlaneEventTransport(props.peerUrl(), props.peerCredential());
    }

    @Bean
    PlaneEventDispatcher planeEventDispatcher(JdbcTemplate jdbc, PlatformTransactionManager txManager,
                                              PlaneProperties props, PlaneEventTransport transport) {
        return new PlaneEventDispatcher(jdbc, txManager, props, transport);
    }

    @Bean
    DispatchSchedule planeEventDispatchSchedule(PlaneEventDispatcher dispatcher) {
        return new DispatchSchedule(dispatcher);
    }

    /** Runs the dispatcher; drains a backlog in consecutive batches. */
    public static class DispatchSchedule {
        private final PlaneEventDispatcher dispatcher;

        DispatchSchedule(PlaneEventDispatcher dispatcher) {
            this.dispatcher = dispatcher;
        }

        @Scheduled(fixedDelayString = "${fsp.plane.dispatch-delay-ms:500}", initialDelayString = "${fsp.plane.dispatch-delay-ms:500}")
        public void run() {
            int n;
            int rounds = 0;
            do {
                n = dispatcher.dispatchOnce();
            } while (n >= PlaneEventDispatcher.BATCH && ++rounds < 20);
        }
    }
}
