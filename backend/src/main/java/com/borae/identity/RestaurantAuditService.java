package com.borae.identity;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
public class RestaurantAuditService {
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final RestaurantAuditEventRepository repository;
    private final RestaurantMembershipRepository membershipRepository;

    public RestaurantAuditService(RestaurantAuditEventRepository repository,
                                  RestaurantMembershipRepository membershipRepository) {
        this.repository = repository;
        this.membershipRepository = membershipRepository;
    }

    @Transactional
    public void record(UUID restaurantId, UserAccount actor, String eventType, String summary, UUID subjectId) {
        String actorRole = membershipRepository
                .findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurantId)
                .map(membership -> membership.getRole().name())
                .orElse("UNKNOWN");
        repository.save(new RestaurantAuditEvent(restaurantId, actor.getId(), actor.getFullName(), actorRole,
                eventType, summary, subjectId));
    }

    @Transactional(readOnly = true)
    public RestaurantAuditPageResponse list(UUID restaurantId, UserAccount actor, int page, int size) {
        RestaurantMembership membership = membershipRepository
                .findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurantId)
                .filter(item -> item.getRestaurant().isActive())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Você não tem acesso a este restaurante."));
        if (membership.getRole() != RestaurantRole.OWNER && membership.getRole() != RestaurantRole.MANAGER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Seu papel não permite consultar o histórico do restaurante.");
        }
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A paginação deve usar página a partir de zero e tamanho entre 1 e 100.");
        }

        PageRequest pageable = PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        Page<RestaurantAuditEvent> events = repository.findByRestaurantId(restaurantId, pageable);
        return RestaurantAuditPageResponse.from(events);
    }
}
