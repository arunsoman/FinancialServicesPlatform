package com.fsp.core.plane;

import java.util.List;

/** Carries a batch of events to the other plane and reports what happened to each. */
public interface PlaneEventTransport {

    List<PlaneEventReceiver.Result> deliver(String sourcePlane, List<PlaneEvent> batch);
}
