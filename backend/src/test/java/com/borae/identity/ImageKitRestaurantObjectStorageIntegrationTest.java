package com.borae.identity;

import org.junit.jupiter.api.Test;
import org.springframework.util.StringUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Teste real e opt-in do ImageKit.
 *
 * Execute com IMAGEKIT_PRIVATE_KEY e IMAGEKIT_URL_ENDPOINT configurados.
 * O teste cria um PNG mínimo em uma pasta de homologação e remove o asset ao final.
 * Sem as duas variáveis, o teste é abortado (não falha a suíte comum).
 */
class ImageKitRestaurantObjectStorageIntegrationTest {

    @Test
    void uploadsAndDeletesAnAssetAgainstTheRealImageKitAccount() throws Exception {
        String privateKey = System.getenv("IMAGEKIT_PRIVATE_KEY");
        String urlEndpoint = System.getenv("IMAGEKIT_URL_ENDPOINT");

        assumeTrue(StringUtils.hasText(privateKey) && StringUtils.hasText(urlEndpoint),
                "Configure IMAGEKIT_PRIVATE_KEY e IMAGEKIT_URL_ENDPOINT para executar a homologação real.");

        ImageKitRestaurantObjectStorage storage =
                new ImageKitRestaurantObjectStorage(privateKey, urlEndpoint);

        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);

        String folder = "/restaurants/_integration-tests/" + UUID.randomUUID();
        RestaurantObjectStorage.StoredObject uploaded = null;
        try {
            uploaded = storage.upload(folder, "imagekit-smoke-test.png", output.toByteArray(), "image/png");

            assertNotNull(uploaded.fileId());
            assertTrue(StringUtils.hasText(uploaded.fileId()));
            assertTrue(StringUtils.hasText(uploaded.publicUrl()));
            assertTrue(uploaded.publicUrl().startsWith(urlEndpoint.replaceAll("/+$", "") + "/"),
                    "A URL retornada deve pertencer ao endpoint configurado do ImageKit.");
        } finally {
            if (uploaded != null) {
                storage.delete(uploaded.fileId());
            }
        }
    }
}
