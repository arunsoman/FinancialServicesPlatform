package com.fsp.core.plane;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;

/**
 * Wires the plane-event machinery. While both planes run in one process (before the split) the
 * transport calls this process's own receiver; once {@code fsp.plane.peer-url} is set it goes over
 * HTTP to the other plane's service.
 */
@Configuration
@EnableConfigurationProperties(PlaneProperties.class)
public class PlaneEventsConfig {

    @Bean
    PlaneEventReceiver planeEventReceiver(JdbcTemplate jdbc, PlatformTransactionManager txManager,
                                          PlaneProperties props, List<PlaneEventHandler> handlers) {
        return new PlaneEventReceiver(jdbc, txManager, props.peerInProcess() ? "back_office" : props.schema(), handlers);
    }

    @Bean
    PlaneEventTransport planeEventTransport(PlaneProperties props, PlaneEventReceiver receiver) {
        return props.peerInProcess()
            ? (source, batch) -> receiver.receive(source, batch)   // same source name as over HTTP: the inbox stays valid across the split
            : new HttpPlaneEventTransport(props.peerUrl(), props.peerCredential());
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
