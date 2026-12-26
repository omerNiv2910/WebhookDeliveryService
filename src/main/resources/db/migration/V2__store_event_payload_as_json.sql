-- Replaces the text column from V1; its note there no longer applies.
-- json, not jsonb: jsonb rewrites the payload and rejects some valid JSON, such as "\u0000".
ALTER TABLE events ALTER COLUMN payload TYPE json USING payload::json;
