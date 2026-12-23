-- Which reading last produced a finding, and which one stopped producing it.
--
-- A finding is written by an upsert keyed on what it says, so reading a message again under a moved
-- version adds and replaces but never takes away: a claim the new instruction refuses would keep its
-- row and go on reaching answers. These two columns are what lets the pass hide it.
--
-- `derived_under` is the version that last produced the row, written on every upsert beside
-- `inferred_at`, which is when. A reading that came to nothing usable writes it too, because it
-- cannot say the claim is gone. **Null means produced under no current version.**
--
-- Nothing stored says which version produced an existing row, so each takes the version its most
-- recently read evidence is marked under. That is the cautious side: a row one of its messages may
-- have stated under the running version is not hidden because another, read again, does not. It is
-- judged when the version next moves. A row none of whose messages carries a mark stays null.
--
-- `retired_under` is the version whose reading no longer found it. Null is the ordinary case and
-- means the row is live. **A mark and not a deletion**, because evidence, closures and collapse
-- verdicts name the identifier, and because a later reading may find the claim again.
--
-- The claim indexes keep retired rows, being partial over `superseded_by` alone. That is what makes
-- a claim found again conflict with its own retired row and come back under the same identifier.
ALTER TABLE commitment ADD COLUMN derived_under text;
ALTER TABLE commitment ADD COLUMN retired_under text;
ALTER TABLE event ADD COLUMN derived_under text;
ALTER TABLE event ADD COLUMN retired_under text;

UPDATE commitment f
SET derived_under = (
    SELECT d.version
    FROM commitment_evidence e
    JOIN derivation d
      ON d.deriver = 'recognition'
     AND d.record_kind = e.record_kind
     AND d.record_source = e.record_source
     AND d.record_native_id = e.record_native_id
    WHERE e.commitment = f.id
    ORDER BY d.derived_at DESC, d.id DESC
    LIMIT 1
);

UPDATE event f
SET derived_under = (
    SELECT d.version
    FROM event_evidence e
    JOIN derivation d
      ON d.deriver = 'recognition'
     AND d.record_kind = e.record_kind
     AND d.record_source = e.record_source
     AND d.record_native_id = e.record_native_id
    WHERE e.event = f.id
    ORDER BY d.derived_at DESC, d.id DESC
    LIMIT 1
);
