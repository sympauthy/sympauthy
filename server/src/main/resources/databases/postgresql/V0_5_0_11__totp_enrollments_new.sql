CREATE TABLE totp_enrollments
(
    id                   uuid      NOT NULL DEFAULT gen_random_uuid(),
    user_id              uuid      NOT NULL,
    secret               bytea     NOT NULL,
    creation_date        timestamp NOT NULL,
    confirmed_date       timestamp,
    session_id           uuid,
    enrolling_session_id uuid,

    PRIMARY KEY (id),
    FOREIGN KEY (user_id) REFERENCES users (id),
    FOREIGN KEY (enrolling_session_id) REFERENCES interactive_flow_sessions (id)
);

CREATE INDEX totp_enrollments__user_id ON totp_enrollments (user_id);
CREATE INDEX totp_enrollments__enrolling_session_id ON totp_enrollments (enrolling_session_id);
