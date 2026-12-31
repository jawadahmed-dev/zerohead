-- A question a tool asked before it does something, while its run waits for the owner (plan 61 §16).
-- It is an approval of an outside call like every other one. As long as a run holds it, the
-- decision goes to that run and wakes nobody.

ALTER TABLE approvals ADD COLUMN held_by TEXT;
CREATE INDEX approvals_held ON approvals (held_by) WHERE held_by IS NOT NULL;
