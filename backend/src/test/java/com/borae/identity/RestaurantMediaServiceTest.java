package com.borae.identity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RestaurantMediaServiceTest {

    @Mock private RestaurantRepository restaurantRepository;
    @Mock private RestaurantMembershipRepository membershipRepository;
    @Mock private RestaurantMediaRepository mediaRepository;
    @Mock private RestaurantObjectStorage storage;
    @Mock private RestaurantImageProcessor imageProcessor;
    @Mock private RestaurantAuditService auditService;

    @InjectMocks private RestaurantMediaService mediaService;

    private UserAccount owner;
    private Restaurant restaurant;
    private UUID restaurantId;

    @BeforeEach
    void setUp() {
        owner = new UserAccount("Owner", "owner@example.com", "hash");
        restaurant = new Restaurant("Boraê", "borae-12345678", "Descrição");
        restaurantId = restaurant.getId();
    }

    @Test
    void userWithoutMembershipCannotListRestaurantMedia() {
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(owner.getId(), restaurantId))
                .thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> mediaService.list(restaurantId, owner));

        assertEquals(403, exception.getStatusCode().value());
        verify(mediaRepository, never()).findAllByRestaurant_IdAndMediaTypeInOrderByCreatedAtDesc(any(), any());
    }

    @Test
    void inactiveMembershipCannotManageRestaurantMedia() {
        RestaurantMembership membership = new RestaurantMembership(owner, restaurant, RestaurantRole.OWNER);
        membership.deactivate();
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(owner.getId(), restaurantId))
                .thenReturn(Optional.of(membership));

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> mediaService.list(restaurantId, owner)).getStatusCode().value());
        verify(mediaRepository, never()).findAllByRestaurant_IdAndMediaTypeInOrderByCreatedAtDesc(any(), any());
    }

    @Test
    void inactiveRestaurantCannotBeUsedToManageMedia() {
        grantRole(RestaurantRole.OWNER);
        ReflectionTestUtils.setField(restaurant, "active", false);

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> mediaService.list(restaurantId, owner)).getStatusCode().value());
        verify(mediaRepository, never()).findAllByRestaurant_IdAndMediaTypeInOrderByCreatedAtDesc(any(), any());
    }

    @Test
    void staffCannotUploadRestaurantMedia() {
        grantRole(RestaurantRole.STAFF);
        MockMultipartFile file = new MockMultipartFile("file", "logo.png", "image/png", new byte[16]);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> mediaService.upload(restaurantId, RestaurantMediaType.LOGO, file, owner));

        assertEquals(403, exception.getStatusCode().value());
        verify(storage, never()).upload(any(), any(), any(), any());
        verify(mediaRepository, never()).save(any());
    }

    @Test
    void memberCannotDeleteMediaThroughAnotherRestaurantsScope() {
        grantRole(RestaurantRole.OWNER);
        UUID foreignMediaId = UUID.randomUUID();
        when(mediaRepository.findByIdAndRestaurant_Id(foreignMediaId, restaurantId)).thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> mediaService.delete(restaurantId, foreignMediaId, owner));

        assertEquals(404, exception.getStatusCode().value());
        verify(mediaRepository, never()).delete(any(RestaurantMedia.class));
        verify(storage, never()).delete(any());
    }

    @Test
    void managerCanUploadRestaurantLogo() {
        grantRole(RestaurantRole.MANAGER);
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
        byte[] original = new byte[16];
        MockMultipartFile file = new MockMultipartFile("file", "logo.png", "image/png", original);
        when(imageProcessor.process(original, "logo.png", "image/png"))
                .thenReturn(new RestaurantImageProcessor.ProcessedImage(new byte[]{1, 2, 3}, "image/webp", "webp", 640, 480));
        when(storage.upload(any(), any(), any(), any()))
                .thenReturn(new RestaurantObjectStorage.StoredObject("file-123", "https://cdn.example/logo.webp"));
        when(mediaRepository.save(any(RestaurantMedia.class))).thenAnswer(invocation -> invocation.getArgument(0));

        RestaurantMediaResponse response = mediaService.upload(restaurantId, RestaurantMediaType.LOGO, file, owner);

        assertEquals("https://cdn.example/logo.webp", response.url());
        verify(mediaRepository).save(any(RestaurantMedia.class));
        verify(storage).upload(any(), any(), any(), any());
        verify(auditService).record(restaurantId, owner, "LOGO_UPLOADED", "Logo do restaurante enviada.", response.id());
    }

    @Test
    void managerCanUploadRestaurantCover() {
        grantRole(RestaurantRole.MANAGER);
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
        byte[] original = new byte[16];
        MockMultipartFile file = new MockMultipartFile("file", "cover.png", "image/png", original);
        when(imageProcessor.process(original, "cover.png", "image/png"))
                .thenReturn(new RestaurantImageProcessor.ProcessedImage(new byte[]{1, 2, 3}, "image/webp", "webp", 1600, 900));
        when(storage.upload(any(), any(), any(), any()))
                .thenReturn(new RestaurantObjectStorage.StoredObject("cover-file", "https://cdn.example/cover.webp"));
        when(mediaRepository.save(any(RestaurantMedia.class))).thenAnswer(invocation -> invocation.getArgument(0));

        RestaurantMediaResponse response = mediaService.upload(restaurantId, RestaurantMediaType.COVER, file, owner);

        assertEquals(RestaurantMediaType.COVER, response.type());
        assertEquals("https://cdn.example/cover.webp", response.url());
        verify(mediaRepository).findFirstByRestaurant_IdAndMediaType(restaurantId, RestaurantMediaType.COVER);
        verify(mediaRepository).save(any(RestaurantMedia.class));
        verify(auditService).record(restaurantId, owner, "COVER_UPLOADED", "Imagem de capa enviada.", response.id());
    }

    @Test
    void imageProcessingFailureDoesNotContactRemoteStorage() {
        grantRole(RestaurantRole.MANAGER);
        byte[] original = new byte[16];
        MockMultipartFile file = new MockMultipartFile("file", "invalid.png", "image/png", original);
        when(imageProcessor.process(original, "invalid.png", "image/png"))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Imagem inválida."));

        assertThrows(ResponseStatusException.class,
                () -> mediaService.upload(restaurantId, RestaurantMediaType.PHOTO, file, owner));

        verify(storage, never()).upload(any(), any(), any(), any());
        verify(mediaRepository, never()).save(any());
        verify(auditService, never()).record(any(), any(), any(), any(), any());
    }

    @Test
    void remoteUploadFailureDoesNotPersistMediaOrAudit() {
        grantRole(RestaurantRole.MANAGER);
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
        byte[] original = new byte[16];
        MockMultipartFile file = new MockMultipartFile("file", "logo.png", "image/png", original);
        when(imageProcessor.process(original, "logo.png", "image/png"))
                .thenReturn(new RestaurantImageProcessor.ProcessedImage(new byte[]{1, 2, 3}, "image/webp", "webp", 640, 480));
        when(storage.upload(any(), any(), any(), any())).thenThrow(new IllegalStateException("ImageKit indisponível"));

        assertThrows(IllegalStateException.class,
                () -> mediaService.upload(restaurantId, RestaurantMediaType.LOGO, file, owner));

        verify(mediaRepository, never()).save(any());
        verify(auditService, never()).record(any(), any(), any(), any(), any());
        verify(storage, never()).delete(any());
    }

    @Test
    void persistenceFailureImmediatelyCleansUpNewRemoteAsset() {
        grantRole(RestaurantRole.MANAGER);
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
        byte[] original = new byte[16];
        MockMultipartFile file = new MockMultipartFile("file", "logo.png", "image/png", original);
        when(imageProcessor.process(original, "logo.png", "image/png"))
                .thenReturn(new RestaurantImageProcessor.ProcessedImage(new byte[]{1, 2, 3}, "image/webp", "webp", 640, 480));
        when(storage.upload(any(), any(), any(), any()))
                .thenReturn(new RestaurantObjectStorage.StoredObject("orphan-file", "https://cdn.example/orphan.webp"));
        when(mediaRepository.save(any(RestaurantMedia.class))).thenThrow(new IllegalStateException("Falha no banco"));

        assertThrows(IllegalStateException.class,
                () -> mediaService.upload(restaurantId, RestaurantMediaType.LOGO, file, owner));

        verify(storage).delete("orphan-file");
        verify(auditService, never()).record(any(), any(), any(), any(), any());
    }


    @Test
    void retriesRemoteCleanupOnceWhenProviderTemporarilyFails() {
        grantRole(RestaurantRole.MANAGER);
        UUID mediaId = UUID.randomUUID();
        RestaurantMedia media = new RestaurantMedia(restaurant, RestaurantMediaType.PHOTO,
                "temporary-delete-file", "https://cdn.example/photo.webp", "image/webp", 3, 640, 480);
        when(mediaRepository.findByIdAndRestaurant_Id(mediaId, restaurantId)).thenReturn(Optional.of(media));
        doThrow(new IllegalStateException("Falha transitória no ImageKit"))
                .doNothing().when(storage).delete("temporary-delete-file");

        mediaService.delete(restaurantId, mediaId, owner);

        verify(mediaRepository).delete(media);
        verify(storage, times(2)).delete("temporary-delete-file");
        verify(auditService).record(restaurantId, owner, "PHOTO_DELETED", "Foto removida da galeria.", mediaId);
    }


    @Test
    void rollbackAfterSuccessfulUploadSchedulesRemoteAssetCleanup() {
        grantRole(RestaurantRole.MANAGER);
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
        byte[] original = new byte[16];
        MockMultipartFile file = new MockMultipartFile("file", "logo.png", "image/png", original);
        when(imageProcessor.process(original, "logo.png", "image/png"))
                .thenReturn(new RestaurantImageProcessor.ProcessedImage(new byte[]{1, 2, 3}, "image/webp", "webp", 640, 480));
        when(storage.upload(any(), any(), any(), any()))
                .thenReturn(new RestaurantObjectStorage.StoredObject("rollback-file", "https://cdn.example/rollback.webp"));
        when(mediaRepository.save(any(RestaurantMedia.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TransactionSynchronizationManager.initSynchronization();
        try {
            mediaService.upload(restaurantId, RestaurantMediaType.LOGO, file, owner);
            var synchronizations = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, synchronizations.size());
            synchronizations.forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        verify(storage).delete("rollback-file");
    }

    @Test
    void failedCoverReplacementCleansNewAssetAndPreservesPreviousRemoteAsset() {
        grantRole(RestaurantRole.MANAGER);
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
        byte[] original = new byte[16];
        MockMultipartFile file = new MockMultipartFile("file", "cover.png", "image/png", original);
        when(imageProcessor.process(original, "cover.png", "image/png"))
                .thenReturn(new RestaurantImageProcessor.ProcessedImage(new byte[]{1, 2, 3}, "image/webp", "webp", 1600, 900));
        when(storage.upload(any(), any(), any(), any()))
                .thenReturn(new RestaurantObjectStorage.StoredObject("new-cover-file", "https://cdn.example/new-cover.webp"));
        RestaurantMedia previous = new RestaurantMedia(restaurant, RestaurantMediaType.COVER,
                "previous-cover-file", "https://cdn.example/previous-cover.webp", "image/webp", 3, 1600, 900);
        when(mediaRepository.findFirstByRestaurant_IdAndMediaType(restaurantId, RestaurantMediaType.COVER))
                .thenReturn(Optional.of(previous));
        doThrow(new IllegalStateException("Falha ao persistir substituição")).when(mediaRepository).flush();

        assertThrows(IllegalStateException.class,
                () -> mediaService.upload(restaurantId, RestaurantMediaType.COVER, file, owner));

        verify(mediaRepository).delete(previous);
        verify(storage).delete("new-cover-file");
        verify(storage, never()).delete("previous-cover-file");
        verify(mediaRepository, never()).save(any(RestaurantMedia.class));
        verify(auditService, never()).record(any(), any(), any(), any(), any());
    }

    private void grantRole(RestaurantRole role) {
        RestaurantMembership membership = new RestaurantMembership(owner, restaurant, role);
        when(membershipRepository.findByUser_IdAndRestaurant_IdAndActiveTrue(owner.getId(), restaurantId))
                .thenReturn(Optional.of(membership));
    }
}
