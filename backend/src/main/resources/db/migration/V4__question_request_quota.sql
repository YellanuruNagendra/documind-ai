-- Operational quota metadata only; no questions, answers or chat history are stored in Phase 4.
CREATE TABLE rag_request_events (
    id uuid PRIMARY KEY,
    owner_user_id uuid NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX rag_request_events_owner_time_idx ON rag_request_events(owner_user_id,created_at);
