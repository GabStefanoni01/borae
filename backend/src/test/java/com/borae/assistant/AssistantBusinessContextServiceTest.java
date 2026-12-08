package com.borae.assistant;

import com.borae.catalog.*;
import com.borae.identity.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AssistantBusinessContextServiceTest {

    @Mock private MenuRepository menus;
    @Mock private MenuCategoryRepository categories;
    @Mock private MenuProductRepository products;
    @Mock private RestaurantBusinessHoursRepository businessHours;

    @Test
    void buildsRestaurantContextFromMenusCategoriesProductsAndHours() {
        UUID restaurantId = UUID.randomUUID();
        UUID menuId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();

        Restaurant restaurant = mock(Restaurant.class);
        when(restaurant.getId()).thenReturn(restaurantId);
        when(restaurant.getName()).thenReturn("Cantina da Praça");
        when(restaurant.getDescription()).thenReturn("Comida caseira");
        when(restaurant.getCategory()).thenReturn("Brasileira");
        when(restaurant.getPublicationStatus()).thenReturn(RestaurantPublicationStatus.PUBLISHED);

        Menu menu = mock(Menu.class);
        when(menu.getId()).thenReturn(menuId);
        when(menu.getName()).thenReturn("Almoço");
        when(menu.getStatus()).thenReturn(MenuStatus.PUBLISHED);
        when(menu.getDescription()).thenReturn("Pratos do dia");

        MenuCategory category = mock(MenuCategory.class);
        when(category.getId()).thenReturn(categoryId);
        when(category.getName()).thenReturn("Pratos feitos");
        when(category.isActive()).thenReturn(true);

        MenuProduct product = mock(MenuProduct.class);
        when(product.getName()).thenReturn("Parmegiana");
        when(product.getDescription()).thenReturn("Frango empanado com molho");
        when(product.getPriceInCents()).thenReturn(3290L);
        when(product.getAvailability()).thenReturn(ProductAvailability.AVAILABLE);
        when(product.getLifecycleStatus()).thenReturn(ProductLifecycleStatus.ACTIVE);
        when(product.getIngredients()).thenReturn(List.of("frango", "queijo", "tomate"));
        when(product.getAddons()).thenReturn(List.of());

        when(menus.findAllByRestaurant_IdOrderByDisplayOrderAscNameAsc(restaurantId)).thenReturn(List.of(menu));
        when(categories.findAllByMenu_IdOrderByDisplayOrderAscNameAsc(menuId)).thenReturn(List.of(category));
        when(products.findAllByCategory_IdOrderByDisplayOrderAscNameAsc(categoryId)).thenReturn(List.of(product));
        when(businessHours.findAllByRestaurant_IdOrderByDayOfWeekAscPositionAsc(restaurantId)).thenReturn(List.of());

        AssistantBusinessContextService service =
                new AssistantBusinessContextService(menus, categories, products, businessHours);
        AssistantBusinessContextService.BusinessContext context = service.build(restaurant);

        assertEquals("Cantina da Praça", context.restaurantName());
        assertEquals("PUBLISHED", context.publicationStatus());
        assertEquals(1, context.totalProducts());
        assertEquals(1, context.includedProducts());
        assertFalse(context.productsTruncated());
        assertEquals("Almoço", context.menus().getFirst().name());
        assertEquals("Pratos feitos", context.menus().getFirst().categories().getFirst().name());
        AssistantBusinessContextService.ProductContext actual =
                context.menus().getFirst().categories().getFirst().products().getFirst();
        assertEquals("Parmegiana", actual.name());
        assertEquals(3290L, actual.priceInCents());
        assertEquals(List.of("frango", "queijo", "tomate"), actual.ingredients());
        verify(businessHours).findAllByRestaurant_IdOrderByDayOfWeekAscPositionAsc(restaurantId);
    }

    @Test
    void boundsProductDetailsAndReportsWhenContextIsTruncated() {
        UUID restaurantId = UUID.randomUUID();
        UUID menuId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        Restaurant restaurant = mock(Restaurant.class);
        when(restaurant.getId()).thenReturn(restaurantId);
        when(restaurant.getPublicationStatus()).thenReturn(RestaurantPublicationStatus.DRAFT);
        Menu menu = mock(Menu.class);
        when(menu.getId()).thenReturn(menuId);
        when(menu.getName()).thenReturn("Menu");
        when(menu.getStatus()).thenReturn(MenuStatus.DRAFT);
        MenuCategory category = mock(MenuCategory.class);
        when(category.getId()).thenReturn(categoryId);
        when(category.getName()).thenReturn("Categoria");
        when(category.isActive()).thenReturn(true);

        List<MenuProduct> manyProducts = java.util.stream.IntStream.range(0, 100)
                .mapToObj(index -> {
                    MenuProduct product = mock(MenuProduct.class);
                    when(product.getAvailability()).thenReturn(ProductAvailability.AVAILABLE);
                    when(product.getLifecycleStatus()).thenReturn(ProductLifecycleStatus.ACTIVE);
                    if (index < 80) {
                        when(product.getName()).thenReturn("Produto " + index);
                        when(product.getIngredients()).thenReturn(List.of());
                        when(product.getAddons()).thenReturn(List.of());
                    }
                    return product;
                }).toList();

        when(menus.findAllByRestaurant_IdOrderByDisplayOrderAscNameAsc(restaurantId)).thenReturn(List.of(menu));
        when(categories.findAllByMenu_IdOrderByDisplayOrderAscNameAsc(menuId)).thenReturn(List.of(category));
        when(products.findAllByCategory_IdOrderByDisplayOrderAscNameAsc(categoryId)).thenReturn(manyProducts);
        when(businessHours.findAllByRestaurant_IdOrderByDayOfWeekAscPositionAsc(restaurantId)).thenReturn(List.of());

        AssistantBusinessContextService service =
                new AssistantBusinessContextService(menus, categories, products, businessHours);
        AssistantBusinessContextService.BusinessContext context = service.build(restaurant);

        assertEquals(100, context.totalProducts());
        assertEquals(80, context.includedProducts());
        assertTrue(context.productsTruncated());
        assertEquals(80, context.menus().getFirst().categories().getFirst().products().size());
    }

    @Test
    void minimizesContextAndOmitsAddressPhoneWhatsappInstagramAndWebsite() throws Exception {
        UUID restaurantId = UUID.randomUUID();
        Restaurant restaurant = new Restaurant("Bistrô do Porto", "bistro-do-porto", "Cozinha costeira contemporânea");
        restaurant.updateProfile(
                "Bistrô do Porto",
                "bistro-do-porto",
                "Cozinha costeira contemporânea",
                "(11) 3333-4444",
                "(11) 99999-8888",
                "@bistrodoporto",
                "https://bistrodoporto.example.com",
                "Rua Privada, 123 - Centro",
                null,
                null,
                "Frutos do mar"
        );

        when(menus.findAllByRestaurant_IdOrderByDisplayOrderAscNameAsc(any())).thenReturn(List.of());
        when(businessHours.findAllByRestaurant_IdOrderByDayOfWeekAscPositionAsc(any())).thenReturn(List.of());

        AssistantBusinessContextService service =
                new AssistantBusinessContextService(menus, categories, products, businessHours);
        AssistantBusinessContextService.BusinessContext context = service.build(restaurant);
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(context);

        assertTrue(json.contains("Bistrô do Porto"));
        assertTrue(json.contains("Cozinha costeira contemporânea"));
        assertTrue(json.contains("Frutos do mar"));
        assertFalse(json.contains("Rua Privada"));
        assertFalse(json.contains("3333-4444"));
        assertFalse(json.contains("99999-8888"));
        assertFalse(json.contains("@bistrodoporto"));
        assertFalse(json.contains("bistrodoporto.example.com"));
        assertFalse(json.contains("\"address\""));
        assertFalse(json.contains("\"phone\""));
        assertFalse(json.contains("\"whatsapp\""));
        assertFalse(json.contains("\"instagram\""));
        assertFalse(json.contains("\"website\""));
    }
}
