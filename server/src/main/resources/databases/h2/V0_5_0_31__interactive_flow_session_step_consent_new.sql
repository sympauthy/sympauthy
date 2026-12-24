CREATE TABLE interactive_flow_session_step_consent
(
    session_id  uuid      NOT NULL,
    scopes      text ARRAY NOT NULL,
    accepted_at timestamp NOT NULL,

    PRIMARY KEY (session_id),
    FOREIGN KEY (session_id) REFERENCES interactive_flow_sessions (id)
);
