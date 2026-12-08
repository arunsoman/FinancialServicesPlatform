package com.fsp.core.plane;

import com.fsp.core.common.ApiException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /internal/v1/plane-events} — the only way events from the other plane get in. The
 * internal credential is enforced on /internal/** by ActorContextFilter; this endpoint is never in
 * the public catalog, so the gateway cannot route a browser here.
 */
@RestController
public class PlaneEventController {

    private final PlaneEventReceiver receiver;
    private final PlaneProperties props;

    public PlaneEventController(PlaneEventReceiver receiver, PlaneProperties props) {
        this.receiver = receiver;
        this.props = props;
    }

    @PostMapping(value = "/internal/v1/plane-events", consumes = MediaType.APPLICATION_JSON_VALUE,
                 produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> receive(@RequestBody String json) {
        PlaneEventWire.Request req = PlaneEventWire.parseRequest(json);
        if (req.source().isBlank() || req.source().equals(props.name())) {
            throw ApiException.badRequest("PLANE_SOURCE_INVALID", "events must come from the other plane");
        }
        return ResponseEntity.ok(PlaneEventWire.response(receiver.receive(req.source(), req.events())));
    }
}
