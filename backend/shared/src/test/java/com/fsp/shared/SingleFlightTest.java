package com.fsp.shared;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SingleFlightTest {

    @Test
    void concurrentRefreshesShareOneSupplierCallWithoutSerializingTheNetworkWork() throws Exception {
        SingleFlight<String> singleFlight = new SingleFlight<>();
        int callers = 8;
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch calling = new CountDownLatch(callers);
        CountDownLatch supplierEntered = new CountDownLatch(1);
        CountDownLatch releaseSupplier = new CountDownLatch(1);
        AtomicInteger refreshes = new AtomicInteger();
        ExecutorService executor = Executors.newFixedThreadPool(callers);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (int i = 0; i < callers; i++) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    calling.countDown();
                    return singleFlight.execute(() -> {
                        refreshes.incrementAndGet();
                        supplierEntered.countDown();
                        try {
                            if (!releaseSupplier.await(5, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("test refresh timed out");
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException("test refresh interrupted");
                        }
                        return "fresh-token";
                    });
                }));
            }
            assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(supplierEntered.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(calling.await(2, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(100);
            releaseSupplier.countDown();
            for (Future<String> result : results) assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo("fresh-token");
            assertThat(refreshes).hasValue(1);
        } finally {
            releaseSupplier.countDown();
            executor.shutdownNow();
        }
    }
}