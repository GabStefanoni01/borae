ALTER TABLE restaurant_media
    DROP CONSTRAINT ck_restaurant_media_type;

ALTER TABLE restaurant_media
    ADD CONSTRAINT ck_restaurant_media_type
        CHECK (media_type IN ('LOGO', 'COVER', 'PHOTO', 'PRODUCT_IMAGE'));

CREATE UNIQUE INDEX uq_restaurant_media_single_cover
    ON restaurant_media (restaurant_id)
    WHERE media_type = 'COVER';
