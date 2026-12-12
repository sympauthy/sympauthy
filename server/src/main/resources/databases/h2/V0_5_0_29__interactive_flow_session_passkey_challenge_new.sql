CREATE TABLE interactive_flow_session_passkey_challenge
(
    session_id    uuid      NOT NULL,
    challenge     bytea     NOT NULL,
    creation_date timestamp NOT NULL,

    PRIMARY KEY (session_id),
    FOREIGN KEY (session_id) REFERENCES interactive_flow_sessions (id)
);
