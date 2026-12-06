--liquibase formatted sql

--changeset premiumcars:054-autowini-km-from-miles
--comment: autowini cars imported with the odometer read as miles (km x 1.609344, Dec 2026) get the km of autowini's search
UPDATE car c
   SET mileage_km = l.mileage_km, updated_at = now()
  FROM auto_import_listing l
 WHERE l.car_id = c.id
   AND l.source = 'AUTOWINI'
   AND c.source = 'AUTOWINI'
   AND l.mileage_km > 0
   AND c.mileage_km BETWEEN l.mileage_km * 1.600 AND l.mileage_km * 1.620;
