ALTER TABLE documents ADD COLUMN ocr_page_count integer NOT NULL DEFAULT 0 CHECK (ocr_page_count >= 0);

CREATE TABLE document_ocr_pages (
    document_id uuid NOT NULL,
    collection_id uuid NOT NULL,
    owner_user_id uuid NOT NULL,
    page_number integer NOT NULL CHECK (page_number BETWEEN 1 AND 500),
    text text NOT NULL CHECK (length(text) BETWEEN 1 AND 1000000),
    engine varchar(80) NOT NULL,
    languages varchar(100) NOT NULL,
    confidence double precision NOT NULL CHECK (confidence >= 0 AND confidence <= 100),
    PRIMARY KEY (document_id, page_number),
    FOREIGN KEY (document_id, collection_id, owner_user_id)
        REFERENCES documents(id, collection_id, owner_user_id) ON DELETE CASCADE
);
CREATE INDEX ocr_pages_owner_idx ON document_ocr_pages(owner_user_id, collection_id, document_id);
