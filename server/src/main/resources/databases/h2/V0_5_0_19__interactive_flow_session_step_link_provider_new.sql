CREATE TABLE interactive_flow_session_step_link_provider
(
    session_id  uuid NOT NULL,
    provider_id text NOT NULL,
    subject     text,

    PRIMARY KEY (session_id),
    FOREIGN KEY (session_id) REFERENCES interactive_flow_sessions (id)
);
