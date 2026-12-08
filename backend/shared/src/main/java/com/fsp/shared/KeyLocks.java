package com.fsp.shared;

import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/** Bounded fair striped locks for short in-memory critical sections; never hold across I/O. */
public final class KeyLocks {

    private final ReentrantLock[] stripes;

    public KeyLocks(int stripeCount) {
        if (stripeCount < 1) throw new IllegalArgumentException("stripeCount must be positive");
        this.stripes = new ReentrantLock[stripeCount];
        for (int i = 0; i < stripeCount; i++) stripes[i] = new ReentrantLock(true);
    }

    public <T> T withLock(String domain, Object key, Supplier<T> work) {
        Objects.requireNonNull(domain);
        Objects.requireNonNull(key);
        Objects.requireNonNull(work);
        int hash = 31 * domain.hashCode() + key.hashCode();
        ReentrantLock lock = stripes[Math.floorMod(hash, stripes.length)];
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }

    public void withLock(String domain, Object key, Runnable work) {
        withLock(domain, key, () -> {
            work.run();
            return null;
        });
    }
}