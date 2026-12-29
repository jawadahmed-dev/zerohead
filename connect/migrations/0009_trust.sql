-- The signed chain is authoritative. A unique claim guards materialized effects
-- in the same D1 batch, including replays of a byte-for-byte identical entry.
CREATE TABLE trust_heads (
  user_id TEXT PRIMARY KEY NOT NULL REFERENCES user(id) ON DELETE CASCADE,
  list_id TEXT NOT NULL,
  head TEXT NOT NULL,
  count INTEGER NOT NULL,
  installations INTEGER NOT NULL,
  trusted INTEGER NOT NULL,
  recovery_id TEXT NOT NULL,
  first_computer_id TEXT
);

-- Existing accounts can have unconfirmed addresses and real linked computers.
CREATE TABLE trust_before (user_id TEXT PRIMARY KEY NOT NULL REFERENCES user(id) ON DELETE CASCADE);
INSERT INTO trust_before SELECT id FROM user;

-- Opt in only sessions issued by a direct sign-in. Old and device-code sessions are not fresh.
ALTER TABLE session ADD COLUMN direct_sign_in INTEGER NOT NULL DEFAULT 0;

CREATE TABLE trust_list_ids (
  user_id TEXT NOT NULL REFERENCES user(id) ON DELETE CASCADE,
  list_id TEXT NOT NULL,
  PRIMARY KEY (user_id, list_id)
);

-- Exists only between the first and last statements of a batch. A failed comparison
-- creates no row, so none of the dependent statements can write anything.
CREATE TABLE trust_claims (mutation TEXT PRIMARY KEY NOT NULL);

CREATE TABLE trust_entries (
  user_id TEXT NOT NULL REFERENCES trust_heads(user_id) ON DELETE CASCADE,
  list_id TEXT NOT NULL,
  number INTEGER NOT NULL,
  hash TEXT NOT NULL,
  bytes BLOB NOT NULL,
  PRIMARY KEY (user_id, list_id, number)
);
CREATE TRIGGER trust_new_list AFTER INSERT ON trust_entries WHEN NEW.number = 0
BEGIN
  INSERT INTO trust_list_ids (user_id, list_id) VALUES (NEW.user_id, NEW.list_id);
END;

ALTER TABLE devices ADD COLUMN key_id TEXT;
ALTER TABLE devices ADD COLUMN sign_public_key TEXT;
ALTER TABLE devices ADD COLUMN last_seen_at INTEGER;
ALTER TABLE devices ADD COLUMN from_before INTEGER NOT NULL DEFAULT 1;
ALTER TABLE devices ADD COLUMN may_approve INTEGER NOT NULL DEFAULT 0;
ALTER TABLE devices ADD COLUMN joined_session TEXT REFERENCES session(id) ON DELETE SET NULL;
CREATE UNIQUE INDEX devices_sign_key ON devices(user_id, key_id) WHERE key_id IS NOT NULL;
CREATE INDEX devices_joined_session ON devices(joined_session) WHERE joined_session IS NOT NULL;

ALTER TABLE computers ADD COLUMN server_id TEXT;
ALTER TABLE computers ADD COLUMN local_app TEXT;
ALTER TABLE computers ADD COLUMN local_app_until INTEGER;
ALTER TABLE computers ADD COLUMN attached_device_id TEXT REFERENCES devices(id) ON DELETE SET NULL;
ALTER TABLE computers ADD COLUMN state TEXT NOT NULL DEFAULT 'active' CHECK (state IN ('active', 'waiting', 'rejoin'));
ALTER TABLE computers ADD COLUMN reserved_by TEXT;
ALTER TABLE computers ADD COLUMN first_trust_proof INTEGER NOT NULL DEFAULT 0;
CREATE INDEX computers_waiting ON computers(created_at) WHERE state = 'waiting';
CREATE INDEX computers_local_app_expiry ON computers(local_app_until) WHERE local_app_until IS NOT NULL;
CREATE INDEX computers_attached_device ON computers(attached_device_id);

CREATE TABLE trust_legacy_accounts (
  user_id TEXT PRIMARY KEY NOT NULL REFERENCES user(id) ON DELETE CASCADE
);
INSERT INTO trust_legacy_accounts SELECT DISTINCT user_id FROM computers;
UPDATE computers SET first_trust_proof = 1;
CREATE TRIGGER computer_legacy_history AFTER INSERT ON computers
WHEN NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = NEW.user_id)
BEGIN
  UPDATE computers SET first_trust_proof = 1 WHERE id = NEW.id
    AND NOT EXISTS (SELECT 1 FROM trust_legacy_accounts WHERE user_id = NEW.user_id);
  INSERT OR IGNORE INTO trust_legacy_accounts(user_id) VALUES (NEW.user_id);
END;

CREATE TABLE trust_approvals (
  id TEXT PRIMARY KEY NOT NULL,
  user_id TEXT NOT NULL REFERENCES trust_heads(user_id) ON DELETE CASCADE,
  ticket_hash TEXT NOT NULL UNIQUE,
  requester TEXT NOT NULL,
  asking_session TEXT REFERENCES session(id) ON DELETE SET NULL,
  kind TEXT NOT NULL,
  name TEXT NOT NULL,
  platform TEXT NOT NULL,
  commitment TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  state TEXT NOT NULL,
  active INTEGER NOT NULL DEFAULT 1,
  refused_by_owner INTEGER NOT NULL DEFAULT 0,
  list_id TEXT,
  head TEXT,
  approver TEXT,
  approver_name TEXT,
  approver_random TEXT,
  offer TEXT,
  random TEXT,
  credential_hash TEXT,
  device_id TEXT,
  computer_id TEXT,
  result_head TEXT,
  result_count INTEGER
);
CREATE UNIQUE INDEX trust_approval_active ON trust_approvals(user_id) WHERE active = 1;
CREATE INDEX trust_approval_expiry ON trust_approvals(expires_at);
CREATE INDEX trust_approval_session ON trust_approvals(asking_session);
CREATE INDEX trust_approval_rate ON trust_approvals(user_id, expires_at);
CREATE TRIGGER trust_approval_fixed BEFORE UPDATE ON trust_approvals
WHEN NEW.commitment IS NOT OLD.commitment
  OR (OLD.random IS NOT NULL AND NEW.random IS NOT OLD.random)
  OR (OLD.offer IS NOT NULL AND NEW.offer IS NOT OLD.offer)
  OR (OLD.approver_random IS NOT NULL AND NEW.approver_random IS NOT OLD.approver_random)
  OR (OLD.list_id IS NOT NULL AND NEW.list_id IS NOT OLD.list_id)
  OR (OLD.head IS NOT NULL AND NEW.head IS NOT OLD.head)
  OR (OLD.approver IS NOT NULL AND NEW.approver IS NOT OLD.approver)
BEGIN
  SELECT RAISE(ABORT, 'approval is bound');
END;

CREATE TABLE trust_codes (
  user_id TEXT NOT NULL REFERENCES user(id) ON DELETE CASCADE,
  purpose TEXT NOT NULL,
  code_hash TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  tries INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, purpose)
);

CREATE TABLE trust_waits (
  user_id TEXT NOT NULL REFERENCES user(id) ON DELETE CASCADE,
  kind TEXT NOT NULL,
  id TEXT NOT NULL UNIQUE,
  requester TEXT NOT NULL,
  asking_session TEXT REFERENCES session(id) ON DELETE SET NULL,
  first_start INTEGER NOT NULL DEFAULT 0,
  at INTEGER NOT NULL,
  asked_at INTEGER NOT NULL,
  entry BLOB,
  credential_hash TEXT,
  PRIMARY KEY (user_id, kind)
);
CREATE INDEX trust_waits_due ON trust_waits(at);
CREATE INDEX trust_wait_session ON trust_waits(asking_session);
CREATE INDEX trust_codes_expiry ON trust_codes(expires_at);

-- Applies to changing a known password too. An email reset also sweeps sessions and
-- any first-confirmation registrations in the post-password hook.
CREATE TRIGGER trust_password_changed AFTER UPDATE OF password ON account
WHEN NEW.password IS NOT NULL AND NEW.password IS NOT OLD.password
BEGIN
  DELETE FROM trust_waits WHERE user_id = NEW.userId AND kind = 'restart';
  UPDATE trust_approvals SET active = 0, state = 'cancelled', credential_hash = NULL
    WHERE user_id = NEW.userId AND active = 1;
  DELETE FROM trust_codes WHERE user_id = NEW.userId;
END;

CREATE TABLE trust_closed (
  id TEXT PRIMARY KEY NOT NULL,
  entry BLOB,
  number INTEGER,
  list_id TEXT,
  expires_at INTEGER NOT NULL
);
CREATE INDEX trust_closed_expiry ON trust_closed(expires_at);
CREATE INDEX trust_closed_list ON trust_closed(list_id);
CREATE TABLE trust_revoked (
  credential_hash TEXT PRIMARY KEY NOT NULL,
  kind TEXT NOT NULL CHECK (kind IN ('computer', 'device')),
  user_id TEXT REFERENCES user(id) ON DELETE SET NULL,
  closure TEXT REFERENCES trust_closed(id) ON DELETE CASCADE,
  list_id TEXT,
  through_number INTEGER,
  needs_close INTEGER NOT NULL DEFAULT 0,
  expires_at INTEGER NOT NULL
);
CREATE INDEX trust_revoked_user ON trust_revoked(user_id);
CREATE INDEX trust_revoked_expiry ON trust_revoked(expires_at);
CREATE INDEX trust_revoked_list ON trust_revoked(list_id, through_number);
CREATE INDEX trust_revoked_close ON trust_revoked(closure, needs_close);

-- Prefixes for removed computers and signed closures. No account row survives deletion.
CREATE TABLE trust_history (
  list_id TEXT NOT NULL,
  number INTEGER NOT NULL,
  hash TEXT NOT NULL,
  bytes BLOB NOT NULL,
  PRIMARY KEY (list_id, number)
);

-- A prefix can only become redundant when a credential or closure expires or a host
-- acknowledges the end. Queue only those lists, instead of rescanning every chain.
CREATE TABLE trust_prune (list_id TEXT PRIMARY KEY NOT NULL);
CREATE TRIGGER trust_prefix_expired BEFORE DELETE ON trust_revoked WHEN OLD.list_id IS NOT NULL
BEGIN
  INSERT OR IGNORE INTO trust_prune VALUES (OLD.list_id);
END;
CREATE TRIGGER trust_closure_expired BEFORE DELETE ON trust_closed WHEN OLD.list_id IS NOT NULL
BEGIN
  INSERT OR IGNORE INTO trust_prune VALUES (OLD.list_id);
END;

-- Retry relay disconnects if a Durable Object is briefly unavailable after the D1 commit.
CREATE TABLE trust_disconnects (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  mutation TEXT NOT NULL,
  computer_id TEXT NOT NULL,
  device_id TEXT,
  kind TEXT NOT NULL CHECK (kind IN ('device', 'rejoin', 'unlink'))
);

CREATE TRIGGER trust_device_deleted BEFORE DELETE ON devices
WHEN OLD.credential_hash IS NOT NULL AND EXISTS (SELECT 1 FROM trust_heads WHERE user_id = OLD.user_id)
BEGIN
  DELETE FROM session WHERE id = OLD.joined_session AND userId = OLD.user_id;
  INSERT OR IGNORE INTO trust_revoked(credential_hash, kind, user_id, expires_at)
    VALUES (OLD.credential_hash, 'device', OLD.user_id, unixepoch('subsec') * 1000 + 34560000000);
END;
CREATE TRIGGER trust_device_signed_out BEFORE UPDATE OF credential_hash ON devices
WHEN OLD.credential_hash IS NOT NULL AND NEW.credential_hash IS NULL
BEGIN
  INSERT OR IGNORE INTO trust_revoked(credential_hash, kind, user_id, expires_at)
    VALUES (OLD.credential_hash, 'device', OLD.user_id, unixepoch('subsec') * 1000 + 34560000000);
END;
CREATE TRIGGER trust_computer_deleted BEFORE DELETE ON computers
WHEN OLD.state != 'waiting' AND EXISTS (SELECT 1 FROM trust_heads WHERE user_id = OLD.user_id)
BEGIN
  INSERT OR IGNORE INTO trust_revoked(credential_hash, kind, user_id, expires_at)
    VALUES (OLD.credential_hash, 'computer', OLD.user_id, unixepoch('subsec') * 1000 + 34560000000);
END;

UPDATE plans SET max_devices = 3 WHERE id = 'free';
