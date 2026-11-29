package com.borae.identity;

import java.time.Instant;
import java.util.UUID;

public record RestaurantAuditEventResponse(
        UUID id,
        UUID actorUserId,
        String eventType,
        String summary,
        UUID subjectId,
        Instant createdAt
) {
    public static RestaurantAuditEventResponse from(RestaurantAuditEvent event) {
        return new RestaurantAuditEventResponse(event.getId(), event.getActorUserId(), event.getEventType(),
                event.getSummary(), event.getSubjectId(), event.getCreatedAt());
    }
}
