CREATE TABLE consents
(
    id                    uuid      NOT NULL DEFAULT gen_random_uuid(),
    user_id               uuid      NOT NULL,
    audience_id           text      NOT NULL,
    client_id             text,
    prompted_by_client_id text      NOT NULL,
    scopes                text[]    NOT NULL,
    user_consented_scopes text[]    NOT NULL DEFAULT '{}',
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
CREATE UNIQUE INDEX consents__user_id_audience_id__where_audience_not_revoked ON consents (user_id, audience_id) WHERE client_id IS NULL AND revoked_at IS NULL;
CREATE UNIQUE INDEX c__user_id_audience_id_client_id__where_client_not_revoked ON consents (user_id, audience_id, client_id) WHERE client_id IS NOT NULL AND revoked_at IS NULL;
