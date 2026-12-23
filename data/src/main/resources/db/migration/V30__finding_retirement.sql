-- Which reading last produced a finding, and which one stopped producing it.
--
-- A finding is written by an upsert keyed on what it says, so reading a message again under a moved
-- version adds and replaces but never takes away: a claim the new instruction refuses would keep its
-- row and go on reaching answers. These two columns are what lets the pass hide it.
--
-- `derived_under` is the version that last produced the row, written on every upsert beside
-- `inferred_at`, which is when. **Null means produced under no current version**, and every existing
-- row starts there: nothing stored says which version produced it, so it is judged at the next
-- reading of the messages it rests on.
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
