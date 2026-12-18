-- HMAC keys avoid persisting account identifiers or network addresses in operational counters.
CREATE TABLE auth_rate_buckets (
    key_hash varchar(64) PRIMARY KEY CHECK (key_hash ~ '^[0-9a-f]{64}$'),
    window_start timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0)
);
CREATE INDEX auth_rate_buckets_window_idx ON auth_rate_buckets(window_start);
CREATE INDEX auth_sessions_expiry_idx ON auth_sessions(expires_at);
