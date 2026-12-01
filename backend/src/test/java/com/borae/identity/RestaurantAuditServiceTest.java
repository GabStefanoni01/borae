package com.borae.identity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
    void ownerCanReadOnlyEventsFromTheirRestaurantAndGetsActorSnapshot() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.OWNER);
        RestaurantAuditEvent event = new RestaurantAuditEvent(restaurant.getId(), actor.getId(), "Ana Souza",
                "OWNER", "PROFILE_UPDATED", "Campos alterados: name", null);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));
        when(repository.findByRestaurantId(eq(restaurant.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(event), PageRequest.of(0, 20), 1));

        RestaurantAuditPageResponse result = service.list(restaurant.getId(), actor, 0, 20);

        assertEquals(1, result.content().size());
        assertEquals("PROFILE_UPDATED", result.content().get(0).eventType());
        assertEquals(actor.getId(), result.content().get(0).actorUserId());
        assertEquals("Ana Souza", result.content().get(0).actorName());
        assertEquals("OWNER", result.content().get(0).actorRole());
        assertEquals(1, result.totalElements());
        assertEquals(1, result.totalPages());
        verify(repository).findByRestaurantId(eq(restaurant.getId()), any(Pageable.class));
    }

    @Test
    void managerCanReadRestaurantAuditHistory() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.MANAGER);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));
        when(repository.findByRestaurantId(eq(restaurant.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        assertEquals(List.of(), service.list(restaurant.getId(), actor, 0, 20).content());
        verify(repository).findByRestaurantId(eq(restaurant.getId()), any(Pageable.class));
    }

    @Test
    void requestsStableDescendingOrderAndUsesRequestedPage() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.OWNER);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));
        when(repository.findByRestaurantId(eq(restaurant.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(2, 10), 25));

        RestaurantAuditPageResponse result = service.list(restaurant.getId(), actor, 2, 10);

        assertEquals(2, result.page());
        assertEquals(10, result.size());
        assertEquals(25, result.totalElements());
        assertEquals(3, result.totalPages());
        assertEquals(false, result.hasNext());
        assertEquals(true, result.hasPrevious());

        var captor = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findByRestaurantId(eq(restaurant.getId()), captor.capture());
        assertEquals(2, captor.getValue().getPageNumber());
        assertEquals(10, captor.getValue().getPageSize());
        assertEquals(Sort.Direction.DESC, captor.getValue().getSort().getOrderFor("createdAt").getDirection());
        assertEquals(Sort.Direction.DESC, captor.getValue().getSort().getOrderFor("id").getDirection());
    }

    @Test
    void rejectsInvalidPaginationBeforeQueryingRepository() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.OWNER);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));

        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor, -1, 20)).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor, 0, 0)).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor, 0, 101)).getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void staffCannotReadRestaurantAuditHistory() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.STAFF);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor, 0, 20));

        assertEquals(403, exception.getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void userWithoutMembershipCannotReadRestaurantAuditHistory() {
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor, 0, 20));

        assertEquals(403, exception.getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void inactiveMembershipCannotReadRestaurantAuditHistory() {
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.empty());

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor, 0, 20)).getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void inactiveRestaurantCannotExposeAuditHistory() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.OWNER);
        ReflectionTestUtils.setField(restaurant, "active", false);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> service.list(restaurant.getId(), actor, 0, 20)).getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void queryingAnotherRestaurantNeverReadsTheActorsOwnRestaurantEvents() {
        Restaurant otherRestaurant = new Restaurant("Outro", "outro-12345678", "Outro restaurante");
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), otherRestaurant.getId()))
                .thenReturn(Optional.empty());

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> service.list(otherRestaurant.getId(), actor, 0, 20)).getStatusCode().value());
        verifyNoInteractions(repository);
    }

    @Test
    void recordsActorSnapshotWithoutCapturingSensitiveValues() {
        RestaurantMembership membership = new RestaurantMembership(actor, restaurant, RestaurantRole.MANAGER);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurant.getId()))
                .thenReturn(Optional.of(membership));

        service.record(restaurant.getId(), actor, "PROFILE_UPDATED", "Campos alterados: phone", null);

        verify(repository).save(org.mockito.ArgumentMatchers.argThat(event ->
                event.getRestaurantId().equals(restaurant.getId())
                        && event.getActorUserId().equals(actor.getId())
                        && event.getActorName().equals("Owner")
                        && event.getActorRole().equals("MANAGER")
                        && event.getEventType().equals("PROFILE_UPDATED")
                        && event.getSummary().equals("Campos alterados: phone")
                        && event.getSubjectId() == null));
    }
}
