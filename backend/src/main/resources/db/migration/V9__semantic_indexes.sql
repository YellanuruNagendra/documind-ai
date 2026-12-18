-- Keep original chunks, page metadata and legacy vectors intact during semantic rebuilds.
CREATE TABLE semantic_index_jobs (
    collection_id uuid PRIMARY KEY,
    owner_user_id uuid NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    status varchar(20) NOT NULL CHECK (status IN ('QUEUED','PROCESSING','READY','FAILED','DISABLED')),
    generation uuid NOT NULL,
    active_generation uuid,
    provider varchar(80) NOT NULL,
    model varchar(200) NOT NULL,
    dimensions integer NOT NULL CHECK (dimensions BETWEEN 1 AND 2000),
    job_token uuid,
    lease_until timestamptz,
    attempts integer NOT NULL DEFAULT 0,
    error_message varchar(300),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(collection_id,owner_user_id),
    FOREIGN KEY(collection_id,owner_user_id) REFERENCES knowledge_collections(id,owner_user_id) ON DELETE CASCADE
);
CREATE TABLE semantic_vectors (
    chunk_id uuid NOT NULL,
    document_id uuid NOT NULL,
    collection_id uuid NOT NULL,
    owner_user_id uuid NOT NULL,
    generation uuid NOT NULL,
    provider varchar(80) NOT NULL,
    model varchar(200) NOT NULL,
    dimensions integer NOT NULL CHECK (dimensions BETWEEN 1 AND 2000),
    text_checksum char(32) NOT NULL,
    embedding vector NOT NULL,
    PRIMARY KEY(chunk_id,generation),
    CHECK (vector_dims(embedding)=dimensions),
    FOREIGN KEY(chunk_id,document_id,collection_id,owner_user_id)
        REFERENCES document_chunks(id,document_id,collection_id,owner_user_id) ON DELETE CASCADE,
    FOREIGN KEY(collection_id,owner_user_id) REFERENCES semantic_index_jobs(collection_id,owner_user_id) ON DELETE CASCADE
);
CREATE INDEX semantic_vectors_scope ON semantic_vectors(collection_id,generation,owner_user_id);
CREATE TABLE semantic_index_events (
    owner_user_id uuid NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX semantic_index_events_owner_time ON semantic_index_events(owner_user_id,created_at);

-- Retrieval uses one owner-scoped contract for both profiles. Staging vectors never appear here.
CREATE VIEW search_chunks AS
SELECT k.* FROM document_chunks k JOIN documents d ON d.id=k.document_id
WHERE k.embedding_provider=d.embedding_provider AND k.embedding_model=d.embedding_model
  AND k.embedding_dimensions=d.embedding_dimensions
UNION ALL
SELECT k.id,k.document_id,k.collection_id,k.owner_user_id,k.chunk_index,k.text,k.page_start,k.page_end,
       k.token_count,s.provider,s.model,s.dimensions,s.embedding,k.metadata,k.created_at,k.bm25_stats
FROM document_chunks k JOIN semantic_vectors s ON s.chunk_id=k.id AND s.text_checksum=md5(k.text)
JOIN semantic_index_jobs j ON j.collection_id=s.collection_id AND j.owner_user_id=s.owner_user_id
WHERE j.enabled AND j.active_generation=s.generation;
