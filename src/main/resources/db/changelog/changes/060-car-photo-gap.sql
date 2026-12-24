--liquibase formatted sql

--changeset premiumcars:060-car-photo-gap
-- Cars imported with fewer photos than their listing has: autowini shows visitors the first 5 only, the rest need its
-- sign-in. They are shown in the admin panel and completed in the background; done_at = completed.
CREATE TABLE car_photo_gap (
    car_id       BIGINT PRIMARY KEY REFERENCES car (id) ON DELETE CASCADE,
    photos_total INTEGER,
    attempts     INTEGER     NOT NULL DEFAULT 0,
    last_error   VARCHAR(500),
    noted_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_try_at  TIMESTAMPTZ,
    next_try_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    done_at      TIMESTAMPTZ
);
CREATE INDEX idx_car_photo_gap_next ON car_photo_gap (next_try_at) WHERE done_at IS NULL;

-- The cars imported with 5 photos or fewer since autowini hides the rest (10 Dec 2026): how many they should have is not known
-- yet; one whose listing has no more is taken off the list when it is asked.
INSERT INTO car_photo_gap (car_id)
SELECT c.id FROM car c
 WHERE c.source = 'AUTOWINI' AND c.source_url IS NOT NULL
   AND c.created_at >= TIMESTAMPTZ '2026-12-10 00:00:00+02'
   AND (SELECT count(*) FROM car_image i WHERE i.car_id = c.id) BETWEEN 1 AND 5;
