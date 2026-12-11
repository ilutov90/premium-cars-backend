--liquibase formatted sql

--changeset premiumcars:056-post-suggestions
-- Cars on the site worth posting to the social networks / mobile.bg (admin panel), per source site, refreshed every
-- morning by SuggestionService: cheap for their model (and year +-1) on that site and of a model in demand
-- (inquiries, our posts and the cars that disappeared from the source in the last 90 days). Replaced on each refresh.
CREATE TABLE post_suggestion (
    source              VARCHAR(20)   NOT NULL,
    car_id              BIGINT        NOT NULL REFERENCES car (id) ON DELETE CASCADE,
    rank                INTEGER       NOT NULL,
    score               NUMERIC(12, 4) NOT NULL,
    inquiries           INTEGER       NOT NULL,
    posted              INTEGER       NOT NULL,
    removed             INTEGER       NOT NULL,
    model_avg_price_eur NUMERIC(14, 2),
    below_avg_pct       NUMERIC(6, 1) NOT NULL,
    price_drop_eur      NUMERIC(14, 2),
    generated_at        TIMESTAMPTZ   NOT NULL,
    PRIMARY KEY (source, car_id)
);
CREATE INDEX idx_post_suggestion_car ON post_suggestion (car_id);

-- A suggestion the admin turned down: left out for 30 days unless the car's price drops below the price then.
CREATE TABLE post_suggestion_dismissed (
    car_id       BIGINT        PRIMARY KEY REFERENCES car (id) ON DELETE CASCADE,
    price_eur    NUMERIC(14, 2),
    dismissed_at TIMESTAMPTZ   NOT NULL,
    dismissed_by VARCHAR(50)
);
