CREATE TABLE interactive_flow_session_type_oauth2_authorize
(
    session_id                uuid NOT NULL,

    client_id                 text,
    redirect_uri              text,
    requested_scopes          text array,
    state                     text,
    nonce                     text,
    code_challenge            text,
    code_challenge_method     text,

    requested_id_token_claims text array NOT NULL DEFAULT ARRAY[],
    requested_userinfo_claims text array NOT NULL DEFAULT ARRAY[],

    invitation_id             uuid,

    request_error             text,

    consent_prompted          boolean   NOT NULL DEFAULT false,
    max_age                   bigint,
    login_prompted            boolean   NOT NULL DEFAULT false,
    select_account_prompted   boolean   NOT NULL DEFAULT false,

    authentication_date       timestamp,
    credential_proven_date    timestamp,
    password_id               uuid,
    passkey_id                uuid,

    consented_scopes          text array,
    consented_at              timestamp,
    consented_by              text,

    granted_scopes            text array,
    granted_at                timestamp,
    granted_by                text,

    PRIMARY KEY (session_id),
    FOREIGN KEY (session_id) REFERENCES interactive_flow_sessions (id)
);

CREATE INDEX interactive_flow_session_type_oauth2_authorize__state ON interactive_flow_session_type_oauth2_authorize (state);
