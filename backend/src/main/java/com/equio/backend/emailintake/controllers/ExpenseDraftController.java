package com.equio.backend.emailintake.controllers;

import com.equio.backend.emailintake.domain.ExpenseDraft;
import com.equio.backend.emailintake.services.ExpenseDraftService;
import com.equio.backend.emailintake.services.EmailDraftProvenanceService;
import com.equio.backend.emailintake.services.PostalDeliveryQueue;
import com.equio.backend.users.services.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/expense-drafts")
public class ExpenseDraftController {
    private final ExpenseDraftService drafts;
    private final UserService users;
    private final PostalDeliveryQueue deliveries;
    private final EmailDraftProvenanceService provenance;

    public ExpenseDraftController(ExpenseDraftService drafts, UserService users, PostalDeliveryQueue deliveries,
                                  EmailDraftProvenanceService provenance) {
        this.drafts = drafts;
        this.users = users;
        this.deliveries = deliveries;
        this.provenance = provenance;
    }

    @GetMapping("/provenance")
    public Set<Long> provenance(@AuthenticationPrincipal UserDetails principal, @RequestParam List<Long> ids) {
        if (ids.size() > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return provenance.findApprovedMovementIds(userId(principal), ids);
    }

    @GetMapping
    public List<ExpenseDraft> list(@AuthenticationPrincipal UserDetails principal, @RequestParam(defaultValue = "0") int page) {
        return drafts.page(userId(principal), 51, Math.max(0L, page) * 50);
    }

    @GetMapping("/{id}")
    public ExpenseDraftService.ReviewDetail detail(@AuthenticationPrincipal UserDetails principal, @PathVariable UUID id,
                                                    @RequestParam(required = false) @Positive
                                                    @Digits(integer = 10, fraction = 2) BigDecimal amount,
                                                    @RequestParam(required = false)
                                                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        if (day != null && (day.getYear() < 1900 || day.getYear() > 9999)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return drafts.detail(userId(principal), id, amount, day);
    }

    @PutMapping("/{id}")
    public ExpenseDraft edit(@AuthenticationPrincipal UserDetails principal, @PathVariable UUID id,
                             @Valid @RequestBody EditRequest request) {
        return drafts.edit(userId(principal), id, request.version(), request.amount(), request.currency(),
                request.description(), request.date(), request.operationDate(), request.categoryId());
    }

    @GetMapping("/review-count")
    public ReviewCount reviewCount(@AuthenticationPrincipal UserDetails principal) {
        return new ReviewCount(deliveries.reviewCount(userId(principal)));
    }

    @PostMapping("/{id}/approve")
    public Approval approve(@AuthenticationPrincipal UserDetails principal, @PathVariable UUID id,
                            @Valid @RequestBody ApprovalRequest request) {
        return new Approval(drafts.approve(userId(principal), id, request.amount(), request.currency(), request.description(),
                request.date(), request.categoryId(), request.version(), request.confirmedExpense(),
                request.reviewedMatchIds() == null ? List.of() : request.reviewedMatchIds()));
    }

    @PostMapping("/{id}/discard")
    public ResponseEntity<Void> discard(@AuthenticationPrincipal UserDetails principal, @PathVariable UUID id,
                                         @RequestParam long version) {
        drafts.discard(userId(principal), id, version);
        return ResponseEntity.noContent().build();
    }

    private long userId(UserDetails principal) {
        return users.requireAuthenticated(principal.getUsername()).getId();
    }

    public record Approval(long movementId) {}
    public record LinkRequest(@NotNull @PositiveOrZero Long version, @NotNull @Positive Long movementId) {}

    @PostMapping("/{id}/link")
    public ResponseEntity<Void> link(@AuthenticationPrincipal UserDetails principal, @PathVariable UUID id,
                                     @Valid @RequestBody LinkRequest request) {
        drafts.link(userId(principal), id, request.version(), request.movementId());
        return ResponseEntity.noContent().build();
    }
    public record ReviewCount(long count) {}

    public record ApprovalRequest(@NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,
                                  @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
                                  @Size(max = 150) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}\\p{Cs}]*$") String description,
                                  @NotNull @PastOrPresent LocalDateTime date, @Positive Long categoryId,
                                  @NotNull @PositiveOrZero Long version, boolean confirmedExpense,
                                  @Size(max = 10) List<@NotNull @Positive Long> reviewedMatchIds) {}

    public record EditRequest(@Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,
                              @Pattern(regexp = "[A-Z]{3}") String currency,
                              @Size(max = 150) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}\\p{Cs}]*$") String description,
                              @PastOrPresent LocalDateTime date, @PastOrPresent LocalDate operationDate,
                              @Positive Long categoryId, @NotNull @PositiveOrZero Long version) {}
}
