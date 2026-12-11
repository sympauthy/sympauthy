CREATE TABLE stream_verifications
(
    client_id    text      NOT NULL,
    request_date timestamp NOT NULL,
    PRIMARY KEY (client_id)
);
