package com.borae.identity;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface RestaurantAuditEventRepository extends JpaRepository<RestaurantAuditEvent, UUID> {
    Page<RestaurantAuditEvent> findByRestaurantId(UUID restaurantId, Pageable pageable);
}
