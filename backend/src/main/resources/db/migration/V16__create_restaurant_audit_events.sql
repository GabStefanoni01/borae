CREATE TABLE restaurant_audit_event (
    id UUID PRIMARY KEY,
    restaurant_id UUID NOT NULL REFERENCES restaurant(id) ON DELETE CASCADE,
    actor_user_id UUID NOT NULL,
    event_type VARCHAR(48) NOT NULL,
    summary VARCHAR(240) NOT NULL,
    subject_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_restaurant_audit_event_restaurant_created
    ON restaurant_audit_event (restaurant_id, created_at DESC);
