package com.equio.backend.shared.events;

public record MovementChangedEvent(Long userId, Long movementId, ChangeKind kind) {
    public enum ChangeKind {
        CREATED, UPDATED, DELETED
    }
}
