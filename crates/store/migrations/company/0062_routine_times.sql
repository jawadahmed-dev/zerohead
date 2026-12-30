-- More HH:MM times on the same days, after at_minute (plan 65).
ALTER TABLE routines ADD COLUMN also TEXT NOT NULL DEFAULT '[]';
-- The reviewed line explicitly marks requests that older apps cannot approve.
ALTER TABLE approvals ADD COLUMN routine_times TEXT;

DROP TRIGGER routine_revision;
CREATE TRIGGER routine_revision AFTER UPDATE OF title,instructions,agent_id,kind,at_minute,also,days,every_hours,time_zone,anchor_at,paused,notify,steps ON routines
BEGIN
    UPDATE routines SET authority_revision=authority_revision+1 WHERE id=NEW.id;
END;
