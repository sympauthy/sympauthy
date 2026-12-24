CREATE TABLE consents
(
    id                    uuid      NOT NULL DEFAULT random_uuid(),
    user_id               uuid      NOT NULL,
    audience_id           text      NOT NULL,
    client_id             text,
    prompted_by_client_id text      NOT NULL,
    scopes                text ARRAY NOT NULL,
    user_consented_scopes text ARRAY NOT NULL DEFAULT ARRAY[],
    consented_at          timestamp NOT NULL,
    updated_at            timestamp NOT NULL,
    revoked_at            timestamp,
    revoked_by            text,
    revoked_by_id         uuid,

    PRIMARY KEY (id),
    FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX consents__user_id ON consents (user_id);
CREATE INDEX consents__audience_id_client_id_consented_at_id ON consents (audience_id, client_id, consented_at, id);
