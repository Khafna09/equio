package com.equio.backend.emailintake.infrastructure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "app.email.postal.enabled", havingValue = "true")
public class PostalInboxRoutes {
    public record Route(UUID inbox, long owner, String address) {}

    private final Map<UUID, Route> routes;

    public PostalInboxRoutes(@Value("${EQUIO_POSTAL_INBOX_ROUTES:}") String configured,
                             @Value("${EQUIO_POSTAL_INBOX_ID:}") String legacyInbox,
                             @Value("${EQUIO_POSTAL_OWNER_ID:0}") long legacyOwner,
                             @Value("${EQUIO_POSTAL_INBOX_ADDRESS:}") String legacyAddress) {
        var entries = new LinkedHashMap<UUID, Route>();
        if (configured.isBlank()) {
            add(entries, legacyInbox, legacyOwner, legacyAddress);
        } else {
            var parts = configured.split(";", -1);
            if (parts.length > 20) throw new IllegalArgumentException("Too many Postal routes for the pilot");
            for (String part : parts) {
                var fields = part.strip().split(",", -1);
                if (fields.length != 3 || fields[2].isBlank()) throw new IllegalArgumentException("Invalid Postal route");
                add(entries, fields[0], Long.parseLong(fields[1].strip()), fields[2]);
            }
        }
        routes = Map.copyOf(entries);
    }

    private static void add(Map<UUID, Route> routes, String id, long owner, String address) {
        UUID inbox = UUID.fromString(id.strip());
        String value = address.strip();
        if (owner <= 0 || !value.isEmpty() && !value.matches("[A-Za-z0-9._+\\-]{1,64}@[A-Za-z0-9.-]{1,190}")) {
            throw new IllegalArgumentException("Invalid Postal owner or address");
        }
        if ((!value.isEmpty() && routes.values().stream().anyMatch(route -> value.equalsIgnoreCase(route.address())))
                || routes.putIfAbsent(inbox, new Route(inbox, owner, value)) != null) {
            throw new IllegalArgumentException("Postal inboxes and addresses must be unique");
        }
    }

    public Optional<Route> resolve(UUID inbox) {
        return Optional.ofNullable(routes.get(inbox));
    }

    public List<Route> all() {
        return List.copyOf(routes.values());
    }
}
