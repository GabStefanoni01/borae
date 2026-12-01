ALTER TABLE restaurant_audit_event
    ADD COLUMN actor_name VARCHAR(160),
    ADD COLUMN actor_role VARCHAR(40);

UPDATE restaurant_audit_event audit_row
SET actor_name = COALESCE(
        (SELECT account.full_name FROM user_account account WHERE account.id = audit_row.actor_user_id),
        'Usuário removido'
    ),
    actor_role = COALESCE(
        (SELECT membership.role
         FROM restaurant_membership membership
         WHERE membership.user_id = audit_row.actor_user_id
           AND membership.restaurant_id = audit_row.restaurant_id
         ORDER BY membership.active DESC, membership.id DESC
         LIMIT 1),
        'UNKNOWN'
    );

ALTER TABLE restaurant_audit_event
    ALTER COLUMN actor_name SET NOT NULL,
    ALTER COLUMN actor_role SET NOT NULL;

CREATE INDEX idx_restaurant_audit_event_restaurant_created_id
    ON restaurant_audit_event (restaurant_id, created_at DESC, id DESC);
