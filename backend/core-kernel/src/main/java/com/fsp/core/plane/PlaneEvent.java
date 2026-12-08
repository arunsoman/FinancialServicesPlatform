package com.fsp.core.plane;

import java.time.Instant;
import java.util.UUID;

/** One outbox event as it travels from one trust plane to the other (ADR-0001 §8.2 step 2). */
public record PlaneEvent(long id, String aggregateType, UUID aggregateId, String eventName,
                         String payload, String correlationId, Instant createdAt) {}
