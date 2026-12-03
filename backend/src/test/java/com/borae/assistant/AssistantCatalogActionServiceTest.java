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
    }

    private void stubProductLookup() {
        when(menus.findAllByRestaurant_IdOrderByDisplayOrderAscNameAsc(restaurant.getId())).thenReturn(List.of(menu));
        when(products.findAllByMenuIdOrderByCategoryAndDisplayOrder(menu.getId())).thenReturn(List.of(product));
    }

    @Test
    void previewDoesNotMutateProduct() {
        stubProductLookup();
        var preview = service.preview(restaurant.getId(), " x-burger ", ProductAvailability.UNAVAILABLE, owner);
        assertEquals(ProductAvailability.AVAILABLE, preview.currentAvailability());
        assertEquals(ProductAvailability.UNAVAILABLE, preview.requestedAvailability());
        assertEquals(ProductAvailability.AVAILABLE, product.getAvailability());
        verify(audit, never()).record(any(), any(), anyString(), anyString(), any());
    }

    @Test
    void explicitConfirmationChangesAvailabilityAndAuditsActor() {
        stubProductLookup();
        var result = service.confirm(restaurant.getId(), "X-Burger", ProductAvailability.AVAILABLE,
                ProductAvailability.UNAVAILABLE, owner);
        assertEquals(ProductAvailability.UNAVAILABLE, product.getAvailability());
        assertEquals(ProductAvailability.UNAVAILABLE, result.requestedAvailability());
        verify(audit).record(eq(restaurant.getId()), eq(owner), eq("ASSISTANT_PRODUCT_AVAILABILITY_CHANGED"),
                contains("X-Burger"), eq(product.getId()));
    }

    @Test
    void stalePreviewIsRejectedWithoutMutation() {
        stubProductLookup();
        product.changeAvailability(ProductAvailability.UNAVAILABLE);
        assertThrows(ResponseStatusException.class, () -> service.confirm(restaurant.getId(), "X-Burger",
                ProductAvailability.AVAILABLE, ProductAvailability.AVAILABLE, owner));
        assertEquals(ProductAvailability.UNAVAILABLE, product.getAvailability());
        verify(audit, never()).record(any(), any(), anyString(), anyString(), any());
    }

    @Test
    void ambiguousProductNameRequiresDisambiguation() {
        when(menus.findAllByRestaurant_IdOrderByDisplayOrderAscNameAsc(restaurant.getId())).thenReturn(List.of(menu));
        MenuCategory otherCategory = new MenuCategory(menu, "Combos", null, 1);
        MenuProduct duplicate = new MenuProduct(otherCategory, "X-Burger", null, 2990L, 0, List.of(), List.of());
        when(products.findAllByMenuIdOrderByCategoryAndDisplayOrder(menu.getId())).thenReturn(List.of(product, duplicate));
        assertThrows(ResponseStatusException.class, () -> service.preview(restaurant.getId(), "X-Burger",
                ProductAvailability.UNAVAILABLE, owner));
    }

    @Test
    void commercialDetailsPreviewDoesNotMutateProduct() {
        stubProductLookup();
        var preview = service.previewCommercialDetails(restaurant.getId(), "X-Burger", 3190L,
                "Hambúrguer artesanal", owner);
        assertEquals(2590L, preview.currentPriceInCents());
        assertEquals(3190L, preview.requestedPriceInCents());
        assertNull(preview.currentDescription());
        assertEquals("Hambúrguer artesanal", preview.requestedDescription());
        assertEquals(2590L, product.getPriceInCents());
        assertNull(product.getDescription());
        verify(audit, never()).record(any(), any(), anyString(), anyString(), any());
    }

    @Test
    void commercialDetailsConfirmationUpdatesOnlyPriceAndDescriptionAndAudits() {
        stubProductLookup();
        var result = service.confirmCommercialDetails(restaurant.getId(), "X-Burger", 2590L, null,
                3190L, "Hambúrguer artesanal", owner);
        assertEquals(3190L, product.getPriceInCents());
        assertEquals("Hambúrguer artesanal", product.getDescription());
        assertEquals(List.of("Pão", "Carne"), product.getIngredients());
        assertEquals(ProductAvailability.AVAILABLE, product.getAvailability());
        assertEquals(3190L, result.requestedPriceInCents());
        verify(audit).record(eq(restaurant.getId()), eq(owner), eq("ASSISTANT_PRODUCT_COMMERCIAL_DETAILS_CHANGED"),
                contains("X-Burger"), eq(product.getId()));
    }

    @Test
    void commercialDetailsConfirmationRejectsStalePreview() {
        stubProductLookup();
        var preview = service.previewCommercialDetails(restaurant.getId(), "X-Burger", 3190L,
                "Nova descrição", owner);
        product.update(category, "X-Burger", "Descrição alterada por outra pessoa", 2790L,
                0, List.of("Pão", "Carne"), List.of());
        assertThrows(ResponseStatusException.class, () -> service.confirmCommercialDetails(restaurant.getId(),
                preview.productName(), preview.currentPriceInCents(), preview.currentDescription(),
                preview.requestedPriceInCents(), preview.requestedDescription(), owner));
        assertEquals(2790L, product.getPriceInCents());
        assertEquals("Descrição alterada por outra pessoa", product.getDescription());
        verify(audit, never()).record(any(), any(), anyString(), anyString(), any());
    }

    @Test
    void commercialDetailsRejectNegativePriceAndOversizedDescription() {
        assertThrows(ResponseStatusException.class, () -> service.previewCommercialDetails(restaurant.getId(),
                "X-Burger", -1L, null, owner));
        assertThrows(ResponseStatusException.class, () -> service.previewCommercialDetails(restaurant.getId(),
                "X-Burger", 1000L, "x".repeat(1001), owner));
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
