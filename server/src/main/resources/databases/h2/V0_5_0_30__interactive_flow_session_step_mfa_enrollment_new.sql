CREATE TABLE interactive_flow_session_step_mfa_enrollment
(
    session_id                 uuid      NOT NULL,
    second_choice_skipped_date timestamp NOT NULL,

    PRIMARY KEY (session_id),
    FOREIGN KEY (session_id) REFERENCES interactive_flow_sessions (id)
);
