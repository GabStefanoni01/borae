package com.borae.identity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class RestaurantService {

    private final RestaurantRepository restaurantRepository;
    private final RestaurantMembershipRepository membershipRepository;
    private final RestaurantBusinessHoursRepository businessHoursRepository;
    private final RestaurantAuditService auditService;

    public RestaurantService(
            RestaurantRepository restaurantRepository,
            RestaurantMembershipRepository membershipRepository,
            RestaurantBusinessHoursRepository businessHoursRepository,
            RestaurantAuditService auditService
    ) {
        this.restaurantRepository = restaurantRepository;
        this.membershipRepository = membershipRepository;
        this.businessHoursRepository = businessHoursRepository;
        this.auditService = auditService;
    }

    @Transactional
    public UserRestaurantAccessResponse create(CreateRestaurantRequest request, UserAccount owner) {
        String name = request.name().trim();
        String description = optionalText(request.description());

        Restaurant restaurant = restaurantRepository.save(
                new Restaurant(name, createSlug(name), description)
        );
        RestaurantMembership membership = membershipRepository.save(
                new RestaurantMembership(owner, restaurant, RestaurantRole.OWNER)
        );

        return UserRestaurantAccessResponse.from(membership);
    }

    @Transactional(readOnly = true)
    public RestaurantProfileResponse getProfile(UUID restaurantId, UserAccount actor) {
        requireProfilePermission(restaurantId, actor);
        Restaurant restaurant = findActiveRestaurant(restaurantId);
        return RestaurantProfileResponse.from(restaurant);
    }

    @Transactional
    public RestaurantProfileResponse updateProfile(
            UUID restaurantId,
            UpdateRestaurantProfileRequest request,
            UserAccount actor
    ) {
        requireProfilePermission(restaurantId, actor);
        Restaurant restaurant = findActiveRestaurant(restaurantId);

        String name = request.name() == null ? restaurant.getName() : request.name().trim();
        if (name.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "O nome do restaurante não pode ficar vazio.");
        }

        String slug = request.slug() == null ? restaurant.getSlug() : normalizeSlug(request.slug());
        if (!slug.equals(restaurant.getSlug())
                && restaurantRepository.existsBySlugAndIdNot(slug, restaurantId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este endereço público já está em uso.");
        }

        if (request.removeCoordinates() && (request.latitude() != null || request.longitude() != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Não envie novas coordenadas junto com a solicitação de remoção.");
        }
        BigDecimal latitude = request.removeCoordinates() ? null
                : request.latitude() == null ? restaurant.getLatitude() : request.latitude();
        BigDecimal longitude = request.removeCoordinates() ? null
                : request.longitude() == null ? restaurant.getLongitude() : request.longitude();
        if ((latitude == null) != (longitude == null)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Latitude e longitude devem ser informadas ou removidas em conjunto."
            );
        }

        String updatedAddress = request.address() == null ? restaurant.getAddress() : optionalText(request.address());
        String updatedCategory = request.category() == null ? restaurant.getCategory() : optionalText(request.category());

        if (restaurant.getPublicationStatus() == RestaurantPublicationStatus.PUBLISHED) {
            validateRequiredFieldsForPublication(name, slug, updatedCategory, updatedAddress);
        }

        String updatedDescription = request.description() == null ? restaurant.getDescription() : optionalText(request.description());
        String updatedPhone = request.phone() == null ? restaurant.getPhone() : optionalText(request.phone());
        String updatedWhatsapp = request.whatsapp() == null ? restaurant.getWhatsapp() : optionalText(request.whatsapp());
        String updatedInstagram = request.instagram() == null ? restaurant.getInstagram() : optionalText(request.instagram());
        String updatedWebsite = request.website() == null ? restaurant.getWebsite() : optionalText(request.website());
        List<String> changedFields = new ArrayList<>();
        addChangedField(changedFields, "name", restaurant.getName(), name);
        addChangedField(changedFields, "slug", restaurant.getSlug(), slug);
        addChangedField(changedFields, "description", restaurant.getDescription(), updatedDescription);
        addChangedField(changedFields, "phone", restaurant.getPhone(), updatedPhone);
        addChangedField(changedFields, "whatsapp", restaurant.getWhatsapp(), updatedWhatsapp);
        addChangedField(changedFields, "instagram", restaurant.getInstagram(), updatedInstagram);
        addChangedField(changedFields, "website", restaurant.getWebsite(), updatedWebsite);
        addChangedField(changedFields, "address", restaurant.getAddress(), updatedAddress);
        addChangedField(changedFields, "latitude", restaurant.getLatitude(), latitude);
        addChangedField(changedFields, "longitude", restaurant.getLongitude(), longitude);
        addChangedField(changedFields, "category", restaurant.getCategory(), updatedCategory);

        restaurant.updateProfile(name, slug, updatedDescription, updatedPhone, updatedWhatsapp,
                updatedInstagram, updatedWebsite, updatedAddress, latitude, longitude, updatedCategory);
        if (!changedFields.isEmpty()) {
            auditService.record(restaurantId, actor, "PROFILE_UPDATED",
                    "Campos alterados: " + String.join(", ", changedFields), null);
        }
        return RestaurantProfileResponse.from(restaurant);
    }

    @Transactional
    public RestaurantProfileResponse publish(UUID restaurantId, UserAccount actor) {
        requireProfilePermission(restaurantId, actor);
        Restaurant restaurant = findActiveRestaurant(restaurantId);
        if (restaurant.getPublicationStatus() == RestaurantPublicationStatus.SUSPENDED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este restaurante está suspenso e não pode ser publicado pelo painel.");
        }
        validateRequiredFieldsForPublication(
                restaurant.getName(),
                restaurant.getSlug(),
                restaurant.getCategory(),
                restaurant.getAddress()
        );
        boolean wasPublished = restaurant.getPublicationStatus() == RestaurantPublicationStatus.PUBLISHED;
        restaurant.publish();
        if (!wasPublished) {
            auditService.record(restaurantId, actor, "RESTAURANT_PUBLISHED", "Perfil do restaurante publicado.", null);
        }
        return RestaurantProfileResponse.from(restaurant);
    }

    private void validateRequiredFieldsForPublication(String name, String slug, String category, String address) {
        List<String> missingFields = new ArrayList<>();
        if (name == null || name.isBlank()) {
            missingFields.add("nome do restaurante");
        }
        if (slug == null || slug.isBlank()) {
            missingFields.add("endereço público (slug)");
        }
        if (category == null || category.isBlank()) {
            missingFields.add("categoria gastronômica");
        }
        if (address == null || address.isBlank()) {
            missingFields.add("endereço");
        }
        if (!missingFields.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Para publicar o restaurante, preencha os campos obrigatórios do perfil: "
                            + String.join(", ", missingFields) + "."
            );
        }
    }

    @Transactional
    public RestaurantProfileResponse unpublish(UUID restaurantId, UserAccount actor) {
        requireProfilePermission(restaurantId, actor);
        Restaurant restaurant = findActiveRestaurant(restaurantId);
        if (restaurant.getPublicationStatus() == RestaurantPublicationStatus.SUSPENDED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este restaurante está suspenso e não pode ser alterado pelo painel.");
        }
        boolean wasPublished = restaurant.getPublicationStatus() == RestaurantPublicationStatus.PUBLISHED;
        restaurant.unpublish();
        if (wasPublished) {
            auditService.record(restaurantId, actor, "RESTAURANT_UNPUBLISHED", "Perfil do restaurante despublicado.", null);
        }
        return RestaurantProfileResponse.from(restaurant);
    }

    @Transactional(readOnly = true)
    public RestaurantAuditPageResponse getAudit(UUID restaurantId, UserAccount actor, int page, int size) {
        findActiveRestaurant(restaurantId);
        return auditService.list(restaurantId, actor, page, size);
    }

    @Transactional(readOnly = true)
    public List<BusinessHoursDayResponse> getBusinessHours(UUID restaurantId, UserAccount actor) {
        requireProfilePermission(restaurantId, actor);
        findActiveRestaurant(restaurantId);

        Map<DayOfWeek, List<BusinessHoursIntervalResponse>> schedule = new EnumMap<>(DayOfWeek.class);
        for (RestaurantBusinessHours entry :
                businessHoursRepository.findAllByRestaurant_IdOrderByDayOfWeekAscPositionAsc(restaurantId)) {
            schedule.computeIfAbsent(entry.getDayOfWeek(), ignored -> new ArrayList<>())
                    .add(new BusinessHoursIntervalResponse(entry.getOpeningTime(), entry.getClosingTime()));
        }

        return schedule.entrySet().stream()
                .map(entry -> new BusinessHoursDayResponse(entry.getKey(), List.copyOf(entry.getValue())))
                .toList();
    }

    @Transactional
    public List<BusinessHoursDayResponse> replaceBusinessHours(
            UUID restaurantId,
            ReplaceBusinessHoursRequest request,
            UserAccount actor
    ) {
        requireProfilePermission(restaurantId, actor);
        Restaurant restaurant = findActiveRestaurant(restaurantId);
        validateBusinessHours(request);

        businessHoursRepository.deleteAllByRestaurant_Id(restaurantId);
        businessHoursRepository.flush();

        List<RestaurantBusinessHours> entries = new ArrayList<>();
        for (BusinessHoursDayRequest day : request.days()) {
            List<BusinessHoursIntervalRequest> intervals = day.intervals().stream()
                    .sorted((first, second) -> first.opensAt().compareTo(second.opensAt()))
                    .toList();

            for (int position = 0; position < intervals.size(); position++) {
                BusinessHoursIntervalRequest interval = intervals.get(position);
                entries.add(new RestaurantBusinessHours(
                        restaurant,
                        day.dayOfWeek(),
                        position,
                        interval.opensAt(),
                        interval.closesAt()
                ));
            }
        }

        businessHoursRepository.saveAll(entries);
        auditService.record(restaurantId, actor, "BUSINESS_HOURS_UPDATED",
                "Grade semanal atualizada: " + request.days().size() + " dia(s) configurado(s).", null);
        return getBusinessHoursAfterReplacement(request);
    }

    private void addChangedField(List<String> fields, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) fields.add(field);
    }

    private List<BusinessHoursDayResponse> getBusinessHoursAfterReplacement(ReplaceBusinessHoursRequest request) {
        return request.days().stream()
                .sorted((first, second) -> first.dayOfWeek().compareTo(second.dayOfWeek()))
                .map(day -> new BusinessHoursDayResponse(
                        day.dayOfWeek(),
                        day.intervals().stream()
                                .sorted((first, second) -> first.opensAt().compareTo(second.opensAt()))
                                .map(interval -> new BusinessHoursIntervalResponse(interval.opensAt(), interval.closesAt()))
                                .toList()
                ))
                .toList();
    }

    private void validateBusinessHours(ReplaceBusinessHoursRequest request) {
        if (request == null || request.days() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe a grade semanal de funcionamento.");
        }

        Set<DayOfWeek> configuredDays = new HashSet<>();
        for (BusinessHoursDayRequest day : request.days()) {
            if (day == null || day.dayOfWeek() == null || day.intervals() == null || day.intervals().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cada dia informado precisa ter ao menos um intervalo.");
            }
            if (!configuredDays.add(day.dayOfWeek())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Não repita o mesmo dia na grade semanal.");
            }

            for (BusinessHoursIntervalRequest interval : day.intervals()) {
                if (interval == null || interval.opensAt() == null || interval.closesAt() == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe os horários de abertura e fechamento.");
                }
            }

            List<BusinessHoursIntervalRequest> intervals = day.intervals().stream()
                    .sorted((first, second) -> first.opensAt().compareTo(second.opensAt()))
                    .toList();
            LocalTime previousClosingTime = null;

            for (BusinessHoursIntervalRequest interval : intervals) {
                if (!interval.closesAt().isAfter(interval.opensAt())) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "O horário de fechamento deve ser posterior ao horário de abertura."
                    );
                }
                if (previousClosingTime != null && interval.opensAt().isBefore(previousClosingTime)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Os intervalos do dia não podem se sobrepor.");
                }
                previousClosingTime = interval.closesAt();
            }
        }
    }

    private String optionalText(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }

    private Restaurant findActiveRestaurant(UUID restaurantId) {
        return restaurantRepository.findById(restaurantId)
                .filter(Restaurant::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Restaurante não encontrado."));
    }

    private void requireProfilePermission(UUID restaurantId, UserAccount actor) {
        RestaurantMembership membership = membershipRepository
                .findByUser_IdAndRestaurant_IdAndActiveTrue(actor.getId(), restaurantId)
                .filter(item -> item.getRestaurant().isActive())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.FORBIDDEN, "Você não tem acesso a este restaurante."
                ));

        if (membership.getRole() != RestaurantRole.OWNER && membership.getRole() != RestaurantRole.MANAGER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Seu papel não permite administrar o perfil.");
        }
    }

    private String normalizeSlug(String value) {
        String normalized = Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9-]", "-")
                .replaceAll("-+", "-")
                .replaceAll("(^-|-$)", "");

        if (normalized.isBlank() || normalized.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "O endereço público informado é inválido.");
        }
        return normalized;
    }

    private String createSlug(String name) {
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");

        if (normalized.isBlank()) normalized = "restaurante";
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        int maxBaseLength = 120 - suffix.length() - 1;
        String base = normalized.substring(0, Math.min(normalized.length(), maxBaseLength));
        return base + "-" + suffix;
    }
}
