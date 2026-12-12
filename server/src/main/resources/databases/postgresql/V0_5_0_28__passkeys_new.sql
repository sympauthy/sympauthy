CREATE TABLE passkeys
(
    id                         uuid      NOT NULL DEFAULT gen_random_uuid(),
    user_id                    uuid      NOT NULL,
    credential_id              bytea     NOT NULL,
    attested_credential_data   bytea     NOT NULL,
    authenticator_attachment   text,
    creation_date              timestamp NOT NULL,
    session_id                 uuid,

    PRIMARY KEY (id),
    FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE UNIQUE INDEX passkeys__credential_id ON passkeys (credential_id);
CREATE INDEX passkeys__user_id ON passkeys (user_id);
