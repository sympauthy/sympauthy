CREATE TABLE audit_events
(
    id                uuid      NOT NULL DEFAULT gen_random_uuid(),
    creation_date     timestamp NOT NULL,
    event             json      NOT NULL,
    trace_id          text,
    span_id           text,
    activity          text      NOT NULL,
    failure           text,
    about_user_id     uuid,
    about_client_id   text,
    actor_client_id   text,
    client_id         text,
    address           text,
    PRIMARY KEY (id)
);

CREATE INDEX audit_events__creation_date ON audit_events (creation_date);

CREATE INDEX audit_events__about_user_id ON audit_events (about_user_id);

CREATE INDEX audit_events__about_client_id ON audit_events (about_client_id);

CREATE INDEX audit_events__actor_client_id ON audit_events (actor_client_id);

CREATE INDEX audit_events__client_id ON audit_events (client_id);
