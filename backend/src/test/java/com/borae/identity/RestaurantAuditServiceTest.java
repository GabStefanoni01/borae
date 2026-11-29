package com.borae.identity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RestaurantAuditServiceTest {
    @Mock private RestaurantAuditEventRepository repository;
    @Mock private RestaurantMembershipRepository membershipRepository;

    private RestaurantAuditService service;
    private UserAccount actor;
    private Restaurant restaurant;

    @BeforeEach
    void setUp() {
        service = new RestaurantAuditService(repository, membershipRepository);
        actor = new UserAccount("Owner", "owner@example.com", "hash");
        restaurant = new Restaurant("Boraê", "borae-12345678", "Descrição");
    }

    @Test
    void ownerCanReadOnlyEventsFromTheirRestaurant() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.OWNER);
        RestaurantAuditEvent event = new RestaurantAuditEvent(restaurant.getId(), actor.getId(),
                "PROFILE_UPDATED", "Campos alterados: name", null);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));
        when(repository.findTop100ByRestaurantIdOrderByCreatedAtDesc(restaurant.getId()))
                .thenReturn(List.of(event));

        List<RestaurantAuditEventResponse> result = service.list(restaurant.getId(), actor);

        assertEquals(1, result.size());
        assertEquals("PROFILE_UPDATED", result.get(0).eventType());
        assertEquals(actor.getId(), result.get(0).actorUserId());
        verify(repository).findTop100ByRestaurantIdOrderByCreatedAtDesc(restaurant.getId());
    }

    @Test
    void managerCanReadRestaurantAuditHistory() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.MANAGER);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));
        when(repository.findTop100ByRestaurantIdOrderByCreatedAtDesc(restaurant.getId())).thenReturn(List.of());

        assertEquals(List.of(), service.list(restaurant.getId(), actor));
        verify(repository).findTop100ByRestaurantIdOrderByCreatedAtDesc(restaurant.getId());
    }

    @Test
    void staffCannotReadRestaurantAuditHistory() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.STAFF);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor));

        assertEquals(403, exception.getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void userWithoutMembershipCannotReadRestaurantAuditHistory() {
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor));

        assertEquals(403, exception.getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void inactiveMembershipCannotReadRestaurantAuditHistory() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.OWNER);
        membership.deactivate();
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.empty());

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor)).getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void inactiveRestaurantCannotExposeAuditHistory() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.OWNER);
        ReflectionTestUtils.setField(restaurant, "active", false);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor)).getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void queryingAnotherRestaurantNeverReadsTheActorsOwnRestaurantEvents() {
        Restaurant otherRestaurant = new Restaurant("Outro", "outro-12345678", "Outro restaurante");
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), otherRestaurant.getId()))
                .thenReturn(Optional.empty());

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> service.list(otherRestaurant.getId(), actor)).getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void recordsActorAndEventWithoutCapturingSensitiveValues() {
        service.record(restaurant.getId(), actor, "PROFILE_UPDATED", "Campos alterados: phone", null);

        verify(repository).save(org.mockito.ArgumentMatchers.argThat(event ->
                event.getRestaurantId().equals(restaurant.getId())
                        && event.getActorUserId().equals(actor.getId())
                        && event.getEventType().equals("PROFILE_UPDATED")
                        && event.getSummary().equals("Campos alterados: phone")
                        && event.getSubjectId() == null));
    }
}
