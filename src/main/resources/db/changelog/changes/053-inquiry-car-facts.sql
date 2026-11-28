--liquibase formatted sql

--changeset premiumcars:053-inquiry-car-facts
-- What each inquiry asked about, kept for statistics: the car's make, model, year, fuel and engine as they were when
-- the inquiry came (an inquiry about a car), or the make, model and "from" year the customer typed (the general form,
-- no fuel). car_kind: CAR / SEARCH / UNKNOWN (an older inquiry whose car is gone, not from the general form);
-- null = not filled yet: the older rows without a car, filled once after startup from their message
-- (InquiryFactsBackfill).
ALTER TABLE inquiry
    ADD COLUMN car_kind      VARCHAR(10),
    ADD COLUMN car_make      VARCHAR(100),
    ADD COLUMN car_model     VARCHAR(100),
    ADD COLUMN car_year      INTEGER,
    ADD COLUMN car_fuel      VARCHAR(20),
    ADD COLUMN car_engine_cc INTEGER,
    ADD COLUMN car_engine    VARCHAR(100),
    ADD COLUMN car_power_hp  INTEGER;

UPDATE inquiry i
SET car_kind = 'CAR', car_make = c.make, car_model = c.model, car_year = c.model_year, car_fuel = c.fuel_type,
    car_engine_cc = c.engine_cc, car_engine = c.engine, car_power_hp = c.power_hp
FROM car c
WHERE c.id = i.car_id;
