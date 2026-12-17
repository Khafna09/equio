package com.equio.backend.emailintake.controllers;

import com.equio.backend.emailintake.infrastructure.PostalWebhookVerifier;
import com.equio.backend.emailintake.infrastructure.PostalInboxRoutes;
import com.equio.backend.emailintake.services.PostalDeliveryQueue;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.UUID;

@RestController
@ConditionalOnProperty(name = "app.email.postal.enabled", havingValue = "true")
public class PostalWebhookController {
    public static final String PATH = "/api/v1/webhooks/postal";
    private final PostalWebhookVerifier verifier;
    private final PostalDeliveryQueue queue;
    private final ObjectMapper json;
    private final PostalInboxRoutes routes;

    public PostalWebhookController(PostalDeliveryQueue queue, ObjectMapper json,
                                   @Value("${EQUIO_POSTAL_WEBHOOK_SECRET}") String secret, PostalInboxRoutes routes) {
        this.verifier = new PostalWebhookVerifier(secret, Clock.systemUTC());
        this.queue = queue;
        this.json = json;
        this.routes = routes;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> receive(@RequestHeader("webhook-id") String id,
                                        @RequestHeader("webhook-timestamp") String timestamp,
                                        @RequestHeader("webhook-signature") String signature,
                                        @RequestBody byte[] body) {
        if (!verifier.isValid(id, timestamp, signature, body)) {
            return ResponseEntity.status(401).build();
        }
        UUID emailId;
        PostalInboxRoutes.Route route;
        try {
            var event = json.readTree(body);
            if (event == null || !event.isObject()) return ResponseEntity.badRequest().build();
            if (!"email.received".equals(event.path("type").asString())) {
                return ResponseEntity.noContent().build();
            }
            var data = event.path("data");
            route = routes.resolve(UUID.fromString(data.path("inbox_id").asString())).orElse(null);
            if (route == null) return ResponseEntity.noContent().build();
            emailId = UUID.fromString(data.path("email_id").asString());
        } catch (JacksonException | IllegalArgumentException ex) {
            return ResponseEntity.badRequest().build();
        }
        queue.enqueue(route.owner(), route.inbox(), emailId);
        return ResponseEntity.accepted().build();
    }
}
