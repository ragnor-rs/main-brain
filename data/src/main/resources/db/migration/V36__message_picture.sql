-- The image a message carried, and what a model read in it.
--
-- One row per message: the reading is a fact about the image and goes when a different one replaces
-- it. The three costs are per picture, so a backlog can be priced from what earlier ones took.
--
-- `described_by` set and `description` null is a picture the reader could not read. It is settled
-- until the reader changes, or an image it can never open would be offered to it for ever.
CREATE TABLE message_picture (
    message_id    bigint      PRIMARY KEY REFERENCES message (id),
    media_type    text        NOT NULL,
    bytes         bytea       NOT NULL,
    kept_at       timestamptz NOT NULL DEFAULT now(),
    description   text,
    described_by  text,
    described_at  timestamptz,
    input_tokens  bigint,
    output_tokens bigint,
    took_millis   bigint,
    CHECK (description IS NULL OR described_by IS NOT NULL)
);

-- Already compressed by whoever encoded the image, so compressing it again costs time and saves nothing.
ALTER TABLE message_picture ALTER COLUMN bytes SET STORAGE EXTERNAL;

CREATE INDEX message_picture_by_reader ON message_picture (described_by);
