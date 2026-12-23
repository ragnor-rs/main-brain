-- Index again every message that could hold a secret, so its span is made from the masked text.
--
-- A span keeps the text it was made from, and one written before secrets were withheld keeps the
-- secret and a vector made from it. What is read back is masked either way; this takes it out of the
-- index itself, and lets the pass count what it withheld in material already stored.
--
-- **Wider than the detector on purpose, and never a second copy of it.** The rules are the domain's
-- and SQL cannot run them, so this picks what they could match: a word that says a secret follows,
-- a link that carries more than a host, or a run of characters long enough to be a key. A message picked for nothing is embedded once more
-- by local compute and comes out the same. Everything else keeps its mark, so an archive is not
-- embedded again whole.
--
-- The mark is moved to a version no pass runs at, which is what makes its record owed again.
UPDATE derivation d
SET version = 'before-secrets-were-withheld'
FROM message m
WHERE d.deriver = 'index'
  AND d.record_kind = 'message'
  AND d.record_source = m.source
  AND d.record_native_id = m.native_id
  AND (m.body ~* '(pass|pwd|pin|token|secret|key|парол|пасс|пин|токен|ключ|პაროლ|ტოკენ|seed|фраз)'
       OR m.body ~ '://[^[:space:]/]*:'
       OR m.body ~ '[A-Za-z0-9_.:/@-]{16,}');
