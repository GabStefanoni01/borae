package com.borae.assistant;

import com.borae.catalog.*;
import com.borae.identity.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.util.*;
 
/** The model never invokes this service; an authenticated manager must preview and explicitly confirm. */
@Service
public class AssistantCatalogActionService {
    private final RestaurantMembershipRepository memberships;
    private final MenuRepository menus;
    private final MenuProductRepository products;
    private final RestaurantAuditService audit;

    public AssistantCatalogActionService(RestaurantMembershipRepository memberships, MenuRepository menus,
                                         MenuProductRepository products, RestaurantAuditService audit) {
        this.memberships = memberships;
        this.menus = menus;
        this.products = products;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public AvailabilityPreview preview(UUID restaurantId, String productName,
                                       ProductAvailability target, UserAccount actor) {
        requireManager(restaurantId, actor);
        MenuProduct product = findUniqueProduct(restaurantId, productName);
        validateEditable(product);
        if (target == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe a disponibilidade desejada.");
        return new AvailabilityPreview(product.getId(), product.getName(), product.getPriceInCents(),
                product.getAvailability(), target, product.getAvailability() == target);
    }

    @Transactional
    public AvailabilityPreview confirm(UUID restaurantId, String productName,
                                       ProductAvailability expectedCurrent, ProductAvailability target,
                                       UserAccount actor) {
        requireManager(restaurantId, actor);
        if (expectedCurrent == null || target == null || expectedCurrent == target) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A confirmação precisa informar estados diferentes.");
        }
        MenuProduct product = findUniqueProduct(restaurantId, productName);
        validateEditable(product);
        if (product.getAvailability() != expectedCurrent) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A disponibilidade mudou desde a prévia. Gere uma nova prévia antes de confirmar.");
        }
        product.changeAvailability(target);
        audit.record(restaurantId, actor, "ASSISTANT_PRODUCT_AVAILABILITY_CHANGED",
                "Disponibilidade de " + product.getName() + " alterada de " + expectedCurrent + " para " + target,
                product.getId());
        return new AvailabilityPreview(product.getId(), product.getName(), product.getPriceInCents(),
                expectedCurrent, target, false);
    }

    @Transactional(readOnly = true)
    public CommercialDetailsPreview previewCommercialDetails(UUID restaurantId, String productName,
                                                              long requestedPriceInCents, String requestedDescription,
                                                              UserAccount actor) {
        requireManager(restaurantId, actor);
        validateCommercialInput(requestedPriceInCents, requestedDescription);
        MenuProduct product = findUniqueProduct(restaurantId, productName);
        validateEditable(product);
        return commercialPreview(product, requestedPriceInCents, normalizeDescription(requestedDescription));
    }

    @Transactional
    public CommercialDetailsPreview confirmCommercialDetails(UUID restaurantId, String productName,
                                                              long expectedPriceInCents, String expectedDescription,
                                                              long requestedPriceInCents, String requestedDescription,
                                                              UserAccount actor) {
        requireManager(restaurantId, actor);
        validateCommercialInput(expectedPriceInCents, expectedDescription);
        validateCommercialInput(requestedPriceInCents, requestedDescription);
        MenuProduct product = findUniqueProduct(restaurantId, productName);
        validateEditable(product);
        String currentDescription = normalizeDescription(product.getDescription());
        String expectedNormalizedDescription = normalizeDescription(expectedDescription);
        if (product.getPriceInCents() != expectedPriceInCents
                || !Objects.equals(currentDescription, expectedNormalizedDescription)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Preço ou descrição mudaram desde a prévia. Gere uma nova prévia antes de confirmar.");
        }
        String nextDescription = normalizeDescription(requestedDescription);
        if (product.getPriceInCents() == requestedPriceInCents
                && Objects.equals(currentDescription, nextDescription)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nenhuma alteração foi solicitada.");
        }
        long oldPrice = product.getPriceInCents();
        product.updateCommercialDetails(nextDescription, requestedPriceInCents);
        audit.record(restaurantId, actor, "ASSISTANT_PRODUCT_COMMERCIAL_DETAILS_CHANGED",
                "Produto " + product.getName() + ": preço de " + oldPrice + " para " + requestedPriceInCents
                        + " centavos; descrição atualizada.", product.getId());
        return commercialPreview(product, requestedPriceInCents, nextDescription);
    }

    private CommercialDetailsPreview commercialPreview(MenuProduct product, long requestedPrice, String requestedDescription) {
        return new CommercialDetailsPreview(product.getId(), product.getName(), product.getPriceInCents(),
                product.getDescription(), requestedPrice, requestedDescription);
    }

    private void validateCommercialInput(long priceInCents, String description) {
        if (priceInCents < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "O preço não pode ser negativo.");
        }
        if (description != null && description.length() > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A descrição deve ter no máximo 1000 caracteres.");
        }
    }

    private String normalizeDescription(String description) {
        return description == null || description.isBlank() ? null : description.trim().replaceAll("\\s+", " ");
    }

    private MenuProduct findUniqueProduct(UUID restaurantId, String name) {
        if (name == null || name.isBlank() || name.trim().length() > 160) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe o nome exato do produto (até 160 caracteres).");
        }
        String wanted = normalize(name);
        List<MenuProduct> matches = menus.findAllByRestaurant_IdOrderByDisplayOrderAscNameAsc(restaurantId)
                .stream()
                .flatMap(menu -> products.findAllByMenuIdOrderByCategoryAndDisplayOrder(menu.getId()).stream())
                .filter(item -> normalize(item.getName()).equals(wanted))
                .toList();
        if (matches.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Não encontrei um produto com esse nome neste restaurante.");
        if (matches.size() > 1) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Há mais de um produto com esse nome. Use um nome mais específico antes de continuar.");
        return matches.get(0);
    }

    private void validateEditable(MenuProduct product) {
        if (product.getLifecycleStatus() != ProductLifecycleStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Produtos arquivados não podem ser alterados.");
        }
        if (product.getCategory().getMenu().getStatus() == MenuStatus.ARCHIVED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cardápios arquivados não podem ser alterados.");
        }
    }

    private void requireManager(UUID restaurantId, UserAccount actor) {
        RestaurantMembership membership = memberships.findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurantId)
                .filter(item -> item.getRestaurant().isActive())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Você não tem acesso a este restaurante."));
        if (membership.getRole() != RestaurantRole.OWNER && membership.getRole() != RestaurantRole.MANAGER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Somente proprietários e gerentes podem confirmar ações do copiloto.");
        }
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public record CommercialDetailsPreview(UUID productId, String productName, long currentPriceInCents,
                                           String currentDescription, long requestedPriceInCents,
                                           String requestedDescription) {}

    public record AvailabilityPreview(UUID productId, String productName, long priceInCents,
                                      ProductAvailability currentAvailability,
                                      ProductAvailability requestedAvailability, boolean alreadyInRequestedState) {}
}
