-- Derived page views (rendered PNGs and extracted page text), keyed by a
-- hash of the source bytes so changed sources never serve stale pages.
-- Entries are deleted together with their document blob (PostgresDocumentStorage.delete)
-- and orphaned rows are reconciled by the existing stale-directory cleanup.
CREATE TABLE document_page_cache (
    document_id uuid NOT NULL,
    cache_name varchar(64) NOT NULL,
    content bytea NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (document_id, cache_name)
);
CREATE INDEX document_page_cache_created_idx ON document_page_cache(created_at);
