-- What the marks in a submission stand for, so that its replies can be restored when they land.
--
-- A request names nobody: what would have been a name, an address or a number is a mark, and only
-- this says which is which. A submission is collected hours later and by whichever process is
-- running then, so the mapping cannot be held in memory.
--
-- **No foreign key to the submission.** The mapping is written between the provider taking a batch
-- and the pass recording it, so there is no row to point at yet. Whatever is older than a submission
-- can be is cleared by the store as the next one is kept.
CREATE TABLE model_submission_marks (
    provider_ref text        NOT NULL,
    request_key  text        NOT NULL,
    marks        jsonb       NOT NULL,
    kept_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (provider_ref, request_key)
);
