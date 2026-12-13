CREATE TABLE interactive_flow_sessions
(
    id                   uuid      NOT NULL DEFAULT random_uuid(),
    version              bigint    NOT NULL DEFAULT 0,
    steps                text array NOT NULL,
    flow_type            text       NOT NULL,
    session_date         timestamp NOT NULL,
    flow_id              text,
    initiating_client_id text,
    expiration_date      timestamp NOT NULL,

    user_id              uuid,
    signed_up            boolean   NOT NULL DEFAULT false,

    mfa_passed_date      timestamp,

    redirect_uri         text,
    redirect_type        text,
    return_state         text,

    ui_locales           text array NOT NULL DEFAULT ARRAY[],
    passkey_usable       boolean,

    completed_steps      text array NOT NULL DEFAULT ARRAY[],
    reopened_step        text,
    complete_date        timestamp,

    cancel_date          timestamp,

    error_date           timestamp,
    error_details_id     text,
    error_description_id text,
    error_values         json,

    started_by_trace_id  text,
    started_by_span_id   text,

    PRIMARY KEY (id),
    FOREIGN KEY (user_id) REFERENCES users (id)
);
