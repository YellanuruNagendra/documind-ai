-- Intentionally independent of documents: uploads write source bytes before metadata.
-- The existing orphan cleanup reconciles interrupted uploads, as for filesystem storage.
CREATE TABLE document_blobs (
    document_id uuid NOT NULL,
    kind varchar(10) NOT NULL CHECK (kind IN ('source', 'preview')),
    content bytea NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (document_id, kind)
);
CREATE INDEX document_blobs_created_idx ON document_blobs(created_at);
