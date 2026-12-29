package com.equio.backend.emailintake.controllers;

import com.equio.backend.emailintake.infrastructure.PostalInboxRoutes;
import com.equio.backend.users.services.UserService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@ConditionalOnProperty(name = "app.email.postal.enabled", havingValue = "true")
public class PostalSetupController {
    private final PostalInboxRoutes routes;
    private final UserService users;

    public PostalSetupController(PostalInboxRoutes routes, UserService users) {
        this.routes = routes;
        this.users = users;
    }

    @GetMapping("/api/v1/expense-drafts/setup")
    public List<String> addresses(@AuthenticationPrincipal UserDetails principal) {
        long owner = users.requireAuthenticated(principal.getUsername()).getId();
        return routes.all().stream().filter(route -> route.owner() == owner && !route.address().isBlank())
                .map(PostalInboxRoutes.Route::address).toList();
    }
}
