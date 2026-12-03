package com.borae.assistant;

import com.borae.catalog.Menu;
import com.borae.catalog.MenuCategory;
import com.borae.catalog.MenuCategoryRepository;
import com.borae.catalog.MenuProduct;
import com.borae.catalog.MenuProductRepository;
import com.borae.catalog.MenuRepository;
import com.borae.identity.Restaurant;
import com.borae.identity.RestaurantBusinessHours;
import com.borae.identity.RestaurantBusinessHoursRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Builds a bounded, read-only snapshot of the selected restaurant's operational setup.
 * This method returns detached DTOs before the model call starts, so no database
 * transaction is held while waiting for the external AI provider.
 */
@Service
public class AssistantBusinessContextService {

    private static final int MAX_PRODUCTS_IN_CONTEXT = 80;
    private static final int MAX_TEXT_LENGTH = 350;

    private final MenuRepository menus;
    private final MenuCategoryRepository categories;
    private final MenuProductRepository products;
    private final RestaurantBusinessHoursRepository businessHours;

    public AssistantBusinessContextService(
            MenuRepository menus,
            MenuCategoryRepository categories,
            MenuProductRepository products,
            RestaurantBusinessHoursRepository businessHours
    ) {
        this.menus = menus;
        this.categories = categories;
        this.products = products;
        this.businessHours = businessHours;
    }

    @Transactional(readOnly = true)
    public BusinessContext build(Restaurant restaurant) {
        UUID restaurantId = restaurant.getId();
        List<MenuContext> menuContexts = new ArrayList<>();
        int totalProducts = 0;
        int includedProducts = 0;
        int unavailableProducts = 0;

        for (Menu menu : menus.findAllByRestaurant_IdOrderByDisplayOrderAscNameAsc(restaurantId)) {
            List<CategoryContext> categoryContexts = new ArrayList<>();
            for (MenuCategory category : categories.findAllByMenu_IdOrderByDisplayOrderAscNameAsc(menu.getId())) {
                List<MenuProduct> categoryProducts =
                        products.findAllByCategory_IdOrderByDisplayOrderAscNameAsc(category.getId());
                List<MenuProduct> activeProducts = categoryProducts.stream()
                        .filter(product -> !product.getLifecycleStatus().name().equals("ARCHIVED"))
                        .toList();
                totalProducts += activeProducts.size();
                List<ProductContext> productContexts = new ArrayList<>();
                for (MenuProduct product : activeProducts) {
                    if (product.getAvailability().name().equals("UNAVAILABLE")) {
                        unavailableProducts++;
                    }
                    if (includedProducts >= MAX_PRODUCTS_IN_CONTEXT) {
                        continue;
                    }
                    productContexts.add(new ProductContext(
                            text(product.getName(), 160),
                            text(product.getDescription(), MAX_TEXT_LENGTH),
                            product.getPriceInCents(),
                            product.getAvailability().name(),
                            product.getLifecycleStatus().name(),
                            product.getIngredients().stream().limit(20).map(value -> text(value, 120)).toList(),
                            product.getAddons().stream().filter(addon -> addon.isActive()).limit(12)
                                    .map(addon -> new AddonContext(text(addon.getName(), 120),
                                            addon.getPriceDeltaInCents())).toList()
                    ));
                    includedProducts++;
                }
                categoryContexts.add(new CategoryContext(
                        text(category.getName(), 120), category.isActive(), activeProducts.size(),
                        List.copyOf(productContexts)
                ));
            }
            menuContexts.add(new MenuContext(text(menu.getName(), 120), menu.getStatus().name(),
                    text(menu.getDescription(), MAX_TEXT_LENGTH), List.copyOf(categoryContexts)));
        }

        List<BusinessHoursContext> hours = businessHours
                .findAllByRestaurant_IdOrderByDayOfWeekAscPositionAsc(restaurantId)
                .stream()
                .map(item -> new BusinessHoursContext(item.getDayOfWeek().name(),
                        item.getOpeningTime().toString(), item.getClosingTime().toString()))
                .toList();

        return new BusinessContext(
                text(restaurant.getName(), 180),
                text(restaurant.getDescription(), 700),
                text(restaurant.getCategory(), 80),
                text(restaurant.getAddress(), 300),
                text(restaurant.getPhone(), 30),
                text(restaurant.getWhatsapp(), 30),
                text(restaurant.getInstagram(), 120),
                text(restaurant.getWebsite(), 255),
                restaurant.getPublicationStatus().name(),
                List.copyOf(menuContexts),
                hours,
                totalProducts,
                unavailableProducts,
                includedProducts,
                totalProducts > includedProducts
        );
    }

    private static String text(String value, int maxLength) {
        if (value == null) return "";
        String normalized = value.trim();
        return normalized.length() <= maxLength ? normalized : normalized.substring(0, maxLength);
    }

    public record BusinessContext(
            String restaurantName, String description, String category, String address,
            String phone, String whatsapp, String instagram, String website, String publicationStatus,
            List<MenuContext> menus, List<BusinessHoursContext> businessHours,
            int totalProducts, int unavailableProducts, int includedProducts, boolean productsTruncated
    ) {}

    public record MenuContext(String name, String status, String description, List<CategoryContext> categories) {}
    public record CategoryContext(String name, boolean active, int productCount, List<ProductContext> products) {}
    public record ProductContext(String name, String description, long priceInCents, String availability,
                                 String lifecycleStatus, List<String> ingredients, List<AddonContext> addons) {}
    public record AddonContext(String name, long priceDeltaInCents) {}
    public record BusinessHoursContext(String dayOfWeek, String opensAt, String closesAt) {}
}
