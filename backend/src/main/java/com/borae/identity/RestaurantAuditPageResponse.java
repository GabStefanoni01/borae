package com.borae.identity;

import org.springframework.data.domain.Page;

import java.util.List;

public record RestaurantAuditPageResponse(
        List<RestaurantAuditEventResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        boolean hasPrevious
) {
    public static RestaurantAuditPageResponse from(Page<RestaurantAuditEvent> events) {
        return new RestaurantAuditPageResponse(
                events.getContent().stream().map(RestaurantAuditEventResponse::from).toList(),
                events.getNumber(),
                events.getSize(),
                events.getTotalElements(),
                events.getTotalPages(),
                events.hasNext(),
                events.hasPrevious()
        );
    }
}
