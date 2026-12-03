package com.borae.assistant;

import com.borae.catalog.*;
import com.borae.identity.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AssistantCatalogActionServiceTest {
    @Mock private RestaurantMembershipRepository memberships;
    @Mock private MenuRepository menus;
    @Mock private MenuProductRepository products;
    @Mock private RestaurantAuditService audit;
    @InjectMocks private AssistantCatalogActionService service;

    private UserAccount owner;
    private Restaurant restaurant;
    private Menu menu;
    private MenuCategory category;
    private MenuProduct product;

    @BeforeEach
    void setUp() {
        owner = new UserAccount("Owner", "owner@example.com", "hash");
        restaurant = new Restaurant("Boraê", "borae-12345678", null);
        menu = new Menu(restaurant, "Principal", null, 0);
        category = new MenuCategory(menu, "Lanches", null, 0);
        product = new MenuProduct(category, "X-Burger", null, 2590L, 0, List.of("Pão", "Carne"), List.of());
        when(memberships.findByUser_IdAndRestaurant_IdAndActiveTrue(owner.getId(), restaurant.getId()))
                .thenReturn(Optional.of(new RestaurantMembership(owner, restaurant, RestaurantRole.OWNER)));
        when(menus.findAllByRestaurant_IdOrderByDisplayOrderAscNameAsc(restaurant.getId())).thenReturn(List.of(menu));
        when(products.findAllByMenuIdOrderByCategoryAndDisplayOrder(menu.getId())).thenReturn(List.of(product));
    }

    @Test
    void previewDoesNotMutateProduct() {
        var preview = service.preview(restaurant.getId(), " x-burger ", ProductAvailability.UNAVAILABLE, owner);
        assertEquals(ProductAvailability.AVAILABLE, preview.currentAvailability());
        assertEquals(ProductAvailability.UNAVAILABLE, preview.requestedAvailability());
        assertEquals(ProductAvailability.AVAILABLE, product.getAvailability());
        verify(audit, never()).record(any(), any(), anyString(), anyString(), any());
    }

    @Test
    void explicitConfirmationChangesAvailabilityAndAuditsActor() {
        var result = service.confirm(restaurant.getId(), "X-Burger", ProductAvailability.AVAILABLE,
                ProductAvailability.UNAVAILABLE, owner);
        assertEquals(ProductAvailability.UNAVAILABLE, product.getAvailability());
        assertEquals(ProductAvailability.UNAVAILABLE, result.requestedAvailability());
        verify(audit).record(eq(restaurant.getId()), eq(owner), eq("ASSISTANT_PRODUCT_AVAILABILITY_CHANGED"),
                contains("X-Burger"), eq(product.getId()));
    }

    @Test
    void stalePreviewIsRejectedWithoutMutation() {
        product.changeAvailability(ProductAvailability.UNAVAILABLE);
        assertThrows(ResponseStatusException.class, () -> service.confirm(restaurant.getId(), "X-Burger",
                ProductAvailability.AVAILABLE, ProductAvailability.AVAILABLE, owner));
        assertEquals(ProductAvailability.UNAVAILABLE, product.getAvailability());
        verify(audit, never()).record(any(), any(), anyString(), anyString(), any());
    }

    @Test
    void ambiguousProductNameRequiresDisambiguation() {
        MenuCategory otherCategory = new MenuCategory(menu, "Combos", null, 1);
        MenuProduct duplicate = new MenuProduct(otherCategory, "X-Burger", null, 2990L, 0, List.of(), List.of());
        when(products.findAllByMenuIdOrderByCategoryAndDisplayOrder(menu.getId())).thenReturn(List.of(product, duplicate));
        assertThrows(ResponseStatusException.class, () -> service.preview(restaurant.getId(), "X-Burger",
                ProductAvailability.UNAVAILABLE, owner));
    }

    @Test
    void staffCannotPreviewOrConfirmActions() {
        when(memberships.findByUser_IdAndRestaurant_IdAndActiveTrue(owner.getId(), restaurant.getId()))
                .thenReturn(Optional.of(new RestaurantMembership(owner, restaurant, RestaurantRole.STAFF)));
        assertThrows(ResponseStatusException.class, () -> service.preview(restaurant.getId(), "X-Burger",
                ProductAvailability.UNAVAILABLE, owner));
        assertThrows(ResponseStatusException.class, () -> service.confirm(restaurant.getId(), "X-Burger",
                ProductAvailability.AVAILABLE, ProductAvailability.UNAVAILABLE, owner));
    }
}
