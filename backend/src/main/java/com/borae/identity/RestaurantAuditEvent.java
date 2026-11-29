package com.borae.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "restaurant_audit_event")
public class RestaurantAuditEvent {
    @Id
    private UUID id;

    @Column(name = "restaurant_id", nullable = false)
    private UUID restaurantId;

    @Column(name = "actor_user_id", nullable = false)
    private UUID actorUserId;

    @Column(name = "event_type", nullable = false, length = 48)
    private String eventType;

    @Column(nullable = false, length = 240)
    private String summary;

    @Column(name = "subject_id")
    private UUID subjectId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RestaurantAuditEvent() {}

    public RestaurantAuditEvent(UUID restaurantId, UUID actorUserId, String eventType, String summary, UUID subjectId) {
        this.id = UUID.randomUUID();
        this.restaurantId = restaurantId;
        this.actorUserId = actorUserId;
        this.eventType = eventType;
        this.summary = summary;
        this.subjectId = subjectId;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getRestaurantId() { return restaurantId; }
    public UUID getActorUserId() { return actorUserId; }
    public String getEventType() { return eventType; }
    public String getSummary() { return summary; }
    public UUID getSubjectId() { return subjectId; }
    public Instant getCreatedAt() { return createdAt; }
}
