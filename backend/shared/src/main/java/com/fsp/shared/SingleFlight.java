package com.fsp.shared;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Coalesces concurrent refresh work without holding a monitor while the supplier runs. */
public final class SingleFlight<T> {

    private final AtomicReference<CompletableFuture<T>> inFlight = new AtomicReference<>();

    public T execute(Supplier<T> supplier) {
        Objects.requireNonNull(supplier);
        while (true) {
            CompletableFuture<T> current = inFlight.get();
            if (current != null) return await(current);

            CompletableFuture<T> created = new CompletableFuture<>();
            if (!inFlight.compareAndSet(null, created)) continue;
            try {
                T value = Objects.requireNonNull(supplier.get(), "single-flight supplier returned null");
                created.complete(value);
                return value;
            } catch (RuntimeException | Error failure) {
                created.completeExceptionally(failure);
                throw failure;
            } finally {
                inFlight.compareAndSet(created, null);
            }
        }
    }

    private T await(CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw new IllegalStateException("single-flight operation failed");
        }
    }
}