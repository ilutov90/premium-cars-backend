--liquibase formatted sql

--changeset premiumcars:055-extra-sea-freight
--comment: an extra sea freight per formula, added only for the chosen makes / models (autowini: EUR 800, Dec 2026)
-- A car of the formula pays the extra sea freight when its make and model match a row (case, spaces and dashes
-- ignored; model null = every model of the make); it counts like the sea freight (also in the duty and VAT percent).
-- Prices already calculated stay until an admin recalculates them.

ALTER TABLE pricing_profile ADD COLUMN extra_sea_freight_eur NUMERIC(12, 2) NOT NULL DEFAULT 0
    CHECK (extra_sea_freight_eur >= 0);
UPDATE pricing_profile SET extra_sea_freight_eur = 800 WHERE id = 'AUTOWINI';

CREATE TABLE pricing_extra_sea_model (
    profile_id VARCHAR(20)  NOT NULL REFERENCES pricing_profile (id),
    brand_code VARCHAR(40),            -- the source menu's make code, for the admin panel
    make       VARCHAR(100) NOT NULL,
    model      VARCHAR(100)            -- null = the whole make
);
CREATE UNIQUE INDEX uq_pricing_extra_sea_model ON pricing_extra_sea_model (profile_id, lower(make), COALESCE(lower(model), ''));
