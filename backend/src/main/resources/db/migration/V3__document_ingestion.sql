ALTER TABLE knowledge_collections ADD COLUMN deleting boolean NOT NULL DEFAULT false;
ALTER TABLE knowledge_collections ADD CONSTRAINT collections_owner_identity UNIQUE (id, owner_user_id);
CREATE TABLE embedding_configuration (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    provider varchar(80) NOT NULL,
    model varchar(200) NOT NULL,
    dimensions integer NOT NULL CHECK (dimensions BETWEEN 1 AND 2000)
);
CREATE TABLE documents (
    id uuid PRIMARY KEY,
    collection_id uuid NOT NULL,
    owner_user_id uuid NOT NULL,
    original_filename varchar(255) NOT NULL,
    mime_type varchar(100) NOT NULL,
    file_size bigint NOT NULL CHECK (file_size > 0),
    checksum char(64) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED','PROCESSING','READY','FAILED','OCR_REQUIRED','DELETING')),
    page_kind varchar(20) CHECK (page_kind IN ('ORIGINAL_PDF','TEXT_PREVIEW')),
    page_count integer,
    chunk_count integer NOT NULL DEFAULT 0,
    embedding_provider varchar(80),
    embedding_model varchar(200),
    embedding_dimensions integer,
    error_message varchar(300),
    attempts integer NOT NULL DEFAULT 0,
    job_token uuid,
    lease_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (id, collection_id, owner_user_id),
    FOREIGN KEY (collection_id, owner_user_id) REFERENCES knowledge_collections(id, owner_user_id)
);
CREATE INDEX documents_collection_idx ON documents(collection_id, owner_user_id, created_at DESC, id);
CREATE INDEX documents_owner_idx ON documents(owner_user_id);
CREATE INDEX documents_checksum_idx ON documents(collection_id, checksum);
CREATE INDEX documents_jobs_idx ON documents(status, lease_until, created_at);
CREATE TABLE document_chunks (
    id uuid PRIMARY KEY,
    document_id uuid NOT NULL,
    collection_id uuid NOT NULL,
    owner_user_id uuid NOT NULL,
    chunk_index integer NOT NULL CHECK (chunk_index >= 0),
    text text NOT NULL CHECK (length(text) > 0),
    page_start integer NOT NULL CHECK (page_start > 0),
    page_end integer NOT NULL CHECK (page_end >= page_start),
    token_count integer NOT NULL CHECK (token_count > 0),
    embedding_provider varchar(80) NOT NULL,
    embedding_model varchar(200) NOT NULL,
    embedding_dimensions integer NOT NULL CHECK (embedding_dimensions BETWEEN 1 AND 2000),
    embedding vector NOT NULL,
    metadata jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (vector_dims(embedding) = embedding_dimensions),
    UNIQUE(document_id, chunk_index),
    FOREIGN KEY (document_id, collection_id, owner_user_id) REFERENCES documents(id, collection_id, owner_user_id) ON DELETE CASCADE
);
CREATE INDEX chunks_scope_idx ON document_chunks(owner_user_id, collection_id, document_id);
CREATE TABLE document_upload_events (
    id uuid PRIMARY KEY,
    owner_user_id uuid NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX upload_events_owner_time_idx ON document_upload_events(owner_user_id,created_at);
