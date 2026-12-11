CREATE TABLE audit_events
(
    id            uuid      NOT NULL DEFAULT gen_random_uuid(),
    creation_date timestamp NOT NULL,
    event         json      NOT NULL,
    trace_id      text,
    span_id       text,
    PRIMARY KEY (id)
);

CREATE INDEX audit_events__creation_date ON audit_events (creation_date);
