package com.borae.identity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
public class RestaurantAuditService {
    private final RestaurantAuditEventRepository repository;
    private final RestaurantMembershipRepository membershipRepository;

    public RestaurantAuditService(RestaurantAuditEventRepository repository,
                                  RestaurantMembershipRepository membershipRepository) {
        this.repository = repository;
        this.membershipRepository = membershipRepository;
    }

    @Transactional
    public void record(UUID restaurantId, UserAccount actor, String eventType, String summary, UUID subjectId) {
        repository.save(new RestaurantAuditEvent(restaurantId, actor.getId(), eventType, summary, subjectId));
    }

    @Transactional(readOnly = true)
    public List<RestaurantAuditEventResponse> list(UUID restaurantId, UserAccount actor) {
        RestaurantMembership membership = membershipRepository
                .findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurantId)
                .filter(item -> item.getRestaurant().isActive())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Você não tem acesso a este restaurante."));
        if (membership.getRole() != RestaurantRole.OWNER && membership.getRole() != RestaurantRole.MANAGER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Seu papel não permite consultar o histórico do restaurante.");
        }
        return repository.findTop100ByRestaurantIdOrderByCreatedAtDesc(restaurantId)
                .stream().map(RestaurantAuditEventResponse::from).toList();
    }
}
