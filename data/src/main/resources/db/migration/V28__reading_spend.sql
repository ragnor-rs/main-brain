-- A question's reading, admitted to the two tables a day's spend is totalled from.
--
-- The free-form answer may read further into the corpus than the ranking it opens with, a round at
-- a time, and each round is a model call billed like any other. What a day may spend on that is
-- bounded as a pass's reading is, so it is recorded where a day's spend is recorded: as charges,
-- since a question makes no submission.
--
-- **A value in the pass column that is not a pass.** `answer` has no watermark and takes no
-- exclusion, which is why `derivation` is not widened with it: nothing marks a record under it. It
-- shares the column because a day's figure is taken per account by one statement, and a second
-- table for one more account would be a second accounting of the same kind of money.
--
-- `model_submission` is widened with it though a question submits nothing, for the reason the
-- admission pass's migration gives: one vocabulary in both tables, so the column means the same
-- thing in each.
--
-- A check constraint cannot be extended in place, so each is replaced. Every row keeps the value
-- it had, and every existing value stays legal.
ALTER TABLE model_submission
    DROP CONSTRAINT model_submission_deriver;

ALTER TABLE model_submission
    ADD CONSTRAINT model_submission_deriver
        CHECK (deriver IN ('index', 'recognition', 'admission', 'answer'));

ALTER TABLE model_charge
    DROP CONSTRAINT model_charge_deriver;

ALTER TABLE model_charge
    ADD CONSTRAINT model_charge_deriver
        CHECK (deriver IN ('index', 'recognition', 'admission', 'answer'));
