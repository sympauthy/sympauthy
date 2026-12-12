CREATE TABLE interactive_flow_session_step_reauthentication
(
    session_id                     uuid NOT NULL,
    user_id                        uuid NOT NULL,
    primary_credential_proven_date timestamp,
    passkey_id                     uuid,

    PRIMARY KEY (session_id),
    FOREIGN KEY (session_id) REFERENCES interactive_flow_sessions (id)
);
