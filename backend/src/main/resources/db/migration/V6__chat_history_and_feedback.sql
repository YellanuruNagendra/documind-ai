CREATE TABLE chat_sessions (
    id uuid PRIMARY KEY,
    owner_user_id uuid NOT NULL,
    collection_id uuid NOT NULL,
    title varchar(120) NOT NULL,
    next_sequence bigint NOT NULL DEFAULT 0,
    pending_request uuid,
    lease_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(id,owner_user_id,collection_id),
    FOREIGN KEY(collection_id,owner_user_id) REFERENCES knowledge_collections(id,owner_user_id) ON DELETE CASCADE
);
CREATE INDEX chats_owner_updated_idx ON chat_sessions(owner_user_id,updated_at DESC,id);
CREATE INDEX chats_collection_idx ON chat_sessions(collection_id,owner_user_id);
CREATE TABLE chat_messages (
    id uuid PRIMARY KEY,
    session_id uuid NOT NULL,
    owner_user_id uuid NOT NULL,
    collection_id uuid NOT NULL,
    client_request_id uuid NOT NULL,
    sequence bigint NOT NULL,
    role varchar(10) NOT NULL CHECK(role IN ('USER','ASSISTANT')),
    status varchar(20) NOT NULL CHECK(status IN ('COMPLETE','PROCESSING','FAILED','SOURCE_REMOVED')),
    content text NOT NULL,
    answer jsonb,
    failure_code varchar(80),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(session_id,sequence),
    UNIQUE(session_id,client_request_id,role),
    UNIQUE(id,owner_user_id),
    UNIQUE(id,owner_user_id,collection_id),
    FOREIGN KEY(session_id,owner_user_id,collection_id) REFERENCES chat_sessions(id,owner_user_id,collection_id) ON DELETE CASCADE
);
CREATE TABLE message_feedback (
    message_id uuid PRIMARY KEY,
    owner_user_id uuid NOT NULL,
    rating smallint NOT NULL CHECK(rating IN (-1,1)),
    reason varchar(1000) NOT NULL DEFAULT '',
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY(message_id,owner_user_id) REFERENCES chat_messages(id,owner_user_id) ON DELETE CASCADE
);
ALTER TABLE document_chunks ADD CONSTRAINT chunks_citation_identity UNIQUE(id,document_id,collection_id,owner_user_id);
CREATE TABLE chat_citations (
    message_id uuid NOT NULL,
    number integer NOT NULL CHECK(number BETWEEN 1 AND 5),
    owner_user_id uuid NOT NULL,
    collection_id uuid NOT NULL,
    document_id uuid NOT NULL,
    chunk_id uuid NOT NULL,
    page_start integer NOT NULL CHECK(page_start>0),
    page_end integer NOT NULL CHECK(page_end>=page_start),
    excerpt text NOT NULL,
    PRIMARY KEY(message_id,number),
    FOREIGN KEY(message_id,owner_user_id,collection_id) REFERENCES chat_messages(id,owner_user_id,collection_id) ON DELETE CASCADE,
    FOREIGN KEY(chunk_id,document_id,collection_id,owner_user_id) REFERENCES document_chunks(id,document_id,collection_id,owner_user_id) ON DELETE CASCADE
);
CREATE INDEX chat_citations_chunk_idx ON chat_citations(chunk_id,message_id);

-- Remove the complete derived answer, not just its source link, before a cited chunk disappears/changes.
CREATE FUNCTION documind_redact_chat_source() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE affected uuid[];
BEGIN
    SELECT array_agg(DISTINCT message_id) INTO affected FROM chat_citations WHERE chunk_id=OLD.id;
    IF affected IS NOT NULL THEN
        PERFORM id FROM chat_messages WHERE id=ANY(affected) ORDER BY id FOR UPDATE;
        UPDATE chat_messages SET status='SOURCE_REMOVED',answer=null,failure_code='SOURCE_REMOVED',
            content='This answer is no longer available because a source document changed or was deleted.'
            WHERE id=ANY(affected);
        DELETE FROM message_feedback WHERE message_id=ANY(affected);
        DELETE FROM chat_citations WHERE message_id=ANY(affected);
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER redact_chat_source_delete BEFORE DELETE ON document_chunks
    FOR EACH ROW EXECUTE FUNCTION documind_redact_chat_source();
CREATE TRIGGER redact_chat_source_update BEFORE UPDATE OF text,page_start,page_end ON document_chunks
    FOR EACH ROW WHEN (OLD.text IS DISTINCT FROM NEW.text OR OLD.page_start IS DISTINCT FROM NEW.page_start OR OLD.page_end IS DISTINCT FROM NEW.page_end)
    EXECUTE FUNCTION documind_redact_chat_source();
CREATE FUNCTION documind_delete_collection_chats() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM chat_sessions WHERE collection_id=NEW.id;
    RETURN NEW;
END $$;
CREATE TRIGGER delete_collection_chats AFTER UPDATE OF deleting ON knowledge_collections
    FOR EACH ROW WHEN (NEW.deleting AND NOT OLD.deleting) EXECUTE FUNCTION documind_delete_collection_chats();
