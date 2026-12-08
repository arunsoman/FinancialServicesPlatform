package com.fsp.core.plane;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The JSON both planes speak on {@code /internal/v1/plane-events}, written and read in one place. */
final class PlaneEventWire {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PlaneEventWire() {}

    static String request(String source, List<PlaneEvent> events) {
        ObjectNode root = MAPPER.createObjectNode().put("source", source);
        ArrayNode arr = root.putArray("events");
        for (PlaneEvent e : events) {
            arr.addObject().put("id", e.id()).put("aggregateType", e.aggregateType())
                .put("aggregateId", e.aggregateId().toString()).put("eventName", e.eventName())
                .put("payload", e.payload()).put("correlationId", e.correlationId())
                .put("createdAt", e.createdAt() == null ? null : e.createdAt().toString());
        }
        return root.toString();
    }

    record Request(String source, List<PlaneEvent> events) {}

    static Request parseRequest(String json) {
        JsonNode body = read(json);
        List<PlaneEvent> events = new ArrayList<>();
        for (JsonNode e : body.path("events")) {
            events.add(new PlaneEvent(e.path("id").asLong(), e.path("aggregateType").asText(),
                UUID.fromString(e.path("aggregateId").asText()), e.path("eventName").asText(),
                e.path("payload").asText(), e.path("correlationId").asText(null),
                e.hasNonNull("createdAt") ? Instant.parse(e.path("createdAt").asText()) : null));
        }
        return new Request(body.path("source").asText(""), events);
    }

    static String response(List<PlaneEventReceiver.Result> results) {
        ObjectNode root = MAPPER.createObjectNode();
        ArrayNode arr = root.putArray("results");
        for (PlaneEventReceiver.Result r : results) {
            arr.addObject().put("id", r.id()).put("outcome", r.outcome().name()).put("detail", r.detail());
        }
        return root.toString();
    }

    static List<PlaneEventReceiver.Result> parseResponse(String json) {
        List<PlaneEventReceiver.Result> out = new ArrayList<>();
        for (JsonNode r : read(json).path("results")) {
            out.add(new PlaneEventReceiver.Result(r.path("id").asLong(),
                PlaneEventReceiver.Outcome.valueOf(r.path("outcome").asText("FAILED")),
                r.path("detail").isNull() || r.path("detail").isMissingNode() ? null : r.path("detail").asText()));
        }
        return out;
    }

    private static JsonNode read(String json) {
        try {
            return MAPPER.readTree(json == null || json.isBlank() ? "{}" : json);
        } catch (Exception e) {
            throw new IllegalArgumentException("unreadable plane-event JSON", e);
        }
    }
}
