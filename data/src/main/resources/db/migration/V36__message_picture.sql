-- The image a message carried, and what a model read in it.
--
-- One row per message: the reading is a fact about the image and goes when a different one replaces
-- it. The three costs are per picture, so a backlog can be priced from what earlier ones took.
--
-- `described_by` set and `description` null is a picture the reader could not read. It is settled
-- until the reader changes, or an image it can never open would be offered to it for ever.
-- `set_aside_at` is when its message was edited and no picture came with it: the image is kept and is
-- no longer taken for what the message shows.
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
    failures      integer     NOT NULL DEFAULT 0,
    set_aside_at  timestamptz,
    CHECK (description IS NULL OR described_by IS NOT NULL)
);

-- Already compressed by whoever encoded the image, so compressing it again costs time and saves nothing.
ALTER TABLE message_picture ALTER COLUMN bytes SET STORAGE EXTERNAL;

CREATE INDEX message_picture_by_reader ON message_picture (described_by);

ALTER TABLE model_charge
    DROP CONSTRAINT model_charge_deriver;

ALTER TABLE model_charge
    ADD CONSTRAINT model_charge_deriver
        CHECK (deriver IN ('index', 'recognition', 'admission', 'answer', 'description'));
