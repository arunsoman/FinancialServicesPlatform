package com.fsp.core.plane;

import java.util.Set;

/**
 * Consumes events that arrive from the other plane. Runs inside the receiver's transaction, together
 * with the inbox row that makes delivery idempotent: throw to roll both back.
 * Throw {@link PlaneEventDeferred} when the event cannot apply YET (something it depends on has not
 * arrived); the sender retries it later without holding up the events behind it.
 */
public interface PlaneEventHandler {

    Set<String> eventNames();

    void handle(PlaneEvent event);
}
