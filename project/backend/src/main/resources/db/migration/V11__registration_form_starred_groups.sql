-- Persist group-level starred (unofficial) flags on registration forms.
ALTER TABLE registration_forms
    ADD COLUMN IF NOT EXISTS starred_groups JSONB NOT NULL DEFAULT '[]'::jsonb;
