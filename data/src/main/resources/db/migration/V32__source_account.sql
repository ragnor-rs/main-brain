-- Operational state per account of a source, rather than one of each per source.
--
-- Two accounts of one source have their own sign-in, their own access and their own visible
-- history, so how current each is, whether it is waiting on somebody and how far it has walked are
-- facts about the account. Records are not touched: their identity stays qualified by source and
-- never by account, and which account observed one is provenance.
--
-- The default assigns the rows already here to the first account, which keeps their progress with
-- it: nothing is walked again. It is dropped at once, because a row written without an account
-- from here on is a mistake and not the first account's.
ALTER TABLE ingest_state ADD COLUMN account text NOT NULL DEFAULT 'main';
ALTER TABLE ingest_state DROP CONSTRAINT ingest_state_pkey;
ALTER TABLE ingest_state ADD PRIMARY KEY (source, account);
ALTER TABLE ingest_state ALTER COLUMN account DROP DEFAULT;

ALTER TABLE backfill_plan ADD COLUMN account text NOT NULL DEFAULT 'main';
ALTER TABLE backfill_plan DROP CONSTRAINT backfill_plan_pkey;
ALTER TABLE backfill_plan ADD PRIMARY KEY (source, account, unit);
ALTER TABLE backfill_plan ALTER COLUMN account DROP DEFAULT;

-- The read that runs every pass asks about one account, so the account leads with the source.
DROP INDEX backfill_plan_outstanding;
CREATE INDEX backfill_plan_outstanding
    ON backfill_plan (source, account, failures, first_seen_at)
    WHERE NOT finished;
