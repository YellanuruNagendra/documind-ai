-- One tokenizer for stored chunks and queries; frequencies are not capped by tsvector positions.
CREATE FUNCTION documind_bm25_stats(input text) RETURNS jsonb
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
    WITH terms AS (
        SELECT lower(token[1]) AS term, count(*) AS frequency
        FROM regexp_matches(input, '[[:alnum:]]+', 'g') AS token GROUP BY lower(token[1])
    )
    SELECT jsonb_build_object('terms', coalesce(jsonb_object_agg(term, frequency), '{}'::jsonb),
                              'length', coalesce(sum(frequency), 0)) FROM terms
$$;

-- Stored generated data backfills existing chunks and follows inserts/text updates atomically.
ALTER TABLE document_chunks ADD COLUMN bm25_stats jsonb
    GENERATED ALWAYS AS (documind_bm25_stats(text)) STORED;
