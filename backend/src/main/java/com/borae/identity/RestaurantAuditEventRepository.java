package com.borae.identity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RestaurantAuditEventRepository extends JpaRepository<RestaurantAuditEvent, UUID> {
    List<RestaurantAuditEvent> findTop100ByRestaurantIdOrderByCreatedAtDesc(UUID restaurantId);
}
