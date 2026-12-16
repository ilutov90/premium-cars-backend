--liquibase formatted sql

--changeset premiumcars:059-drop-inquiry-heard-from
-- The inquiry form no longer asks where the customer heard of us.
ALTER TABLE inquiry DROP COLUMN IF EXISTS heard_from;
