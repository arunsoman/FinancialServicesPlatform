package com.fsp.core.plane;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Runs {@link PlaneGuard} once every singleton exists (Flyway has migrated) and before any
 * lifecycle starts — so a refused plane never opens its port or runs a scheduled dispatch.
 */
public final class PlaneGuardHook implements SmartInitializingSingleton {

    private final PlaneProperties plane;
    private final JdbcTemplate db;
    private final PlaneGuard.Credentials credentials;

    public PlaneGuardHook(PlaneProperties plane, JdbcTemplate db, String gatewayCredential) {
        this.plane = plane;
        this.db = db;
        this.credentials = new PlaneGuard.Credentials(gatewayCredential, plane.peerCredential(), plane.inboundCredential());
    }

    @Override
    public void afterSingletonsInstantiated() {
        PlaneGuard.enforce(plane, db, credentials, PlaneGuardHook.class.getClassLoader());
    }
}
