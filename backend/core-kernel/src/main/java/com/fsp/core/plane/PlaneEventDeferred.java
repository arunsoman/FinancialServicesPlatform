package com.fsp.core.plane;

/** The event cannot apply yet; the sender retries it with back-off. Not an error. */
public class PlaneEventDeferred extends RuntimeException {
    public PlaneEventDeferred(String reason) {
        super(reason, null, false, false);
    }
}
