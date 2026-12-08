package com.fsp.core.plane;

import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.List;

/** Delivers to the other plane's {@code POST /internal/v1/plane-events} with its internal credential. */
public class HttpPlaneEventTransport implements PlaneEventTransport {

    private final RestClient rest;
    private final String credential;

    public HttpPlaneEventTransport(String peerUrl, String credential) {
        this.rest = RestClient.builder().baseUrl(peerUrl).build();
        this.credential = credential;
    }

    @Override
    public List<PlaneEventReceiver.Result> deliver(String sourcePlane, List<PlaneEvent> batch) {
        String body = rest.post().uri("/internal/v1/plane-events")
            .contentType(MediaType.APPLICATION_JSON)
            .header("X-FSP-Internal-Credential", credential)
            .body(PlaneEventWire.request(sourcePlane, batch))
            .retrieve().body(String.class);
        return PlaneEventWire.parseResponse(body);
    }
}
