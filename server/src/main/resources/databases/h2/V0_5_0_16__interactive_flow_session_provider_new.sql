CREATE TABLE interactive_flow_session_provider
(
    session_id                       uuid NOT NULL,
    provider_id                      text NOT NULL,
    provider_nonce_json_web_token_id uuid,
    provider_code_verifier           text NOT NULL,
    redirect_date                    timestamp NOT NULL,

    PRIMARY KEY (session_id),
    FOREIGN KEY (session_id) REFERENCES interactive_flow_sessions (id)
);
