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
UPDATE session SET ipAddress = NULL WHERE ipAddress IS NOT NULL;
ALTER TABLE user ADD COLUMN password_version INTEGER NOT NULL DEFAULT 0;
-- Raised when a removal, a recovery or a restart ends sign-ins, so that a device code taken
-- just before cannot finish as a new session.
ALTER TABLE user ADD COLUMN sessions_ended INTEGER NOT NULL DEFAULT 0;

-- Google starts before we know the account. Save the current reset sequence in
-- the provider flow so only a reset of the eventual account invalidates it.
CREATE TABLE reset_clock (id INTEGER PRIMARY KEY CHECK (id = 1), n INTEGER NOT NULL);
INSERT INTO reset_clock VALUES (1, 0);
ALTER TABLE user ADD COLUMN last_reset INTEGER NOT NULL DEFAULT 0;

-- A reset can set the first password between sign-up creating the user and
-- inserting its credential. Do not accept a second credential in that case.
CREATE TRIGGER one_password BEFORE INSERT ON account
WHEN NEW.providerId = 'credential' AND EXISTS (
  SELECT 1 FROM account WHERE userId = NEW.userId AND providerId = 'credential'
)
BEGIN
  SELECT RAISE(ABORT, 'password already set');
END;

CREATE TABLE sign_in_networks (
  user_id TEXT NOT NULL REFERENCES user(id) ON DELETE CASCADE,
  network TEXT NOT NULL,
  seen_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, network)
);
CREATE INDEX sign_in_network_expiry ON sign_in_networks(seen_at);

-- Each in-flight attempt occupies one place. Only failures keep their places.
CREATE TABLE password_attempts (
  id TEXT PRIMARY KEY NOT NULL,
  network TEXT,
  address TEXT NOT NULL,
  unknown_network INTEGER NOT NULL,
  pending INTEGER NOT NULL DEFAULT 0,
  at INTEGER NOT NULL
);
CREATE INDEX password_attempt_network ON password_attempts(network, at);
CREATE INDEX password_attempt_pair ON password_attempts(address, network, at);
CREATE INDEX password_attempt_unknown ON password_attempts(address, unknown_network, at);
CREATE INDEX password_attempt_expiry ON password_attempts(at);
CREATE INDEX password_pending_expiry ON password_attempts(at) WHERE pending = 1;

CREATE TABLE password_requests (
  request_hash TEXT PRIMARY KEY NOT NULL,
  user_id TEXT NOT NULL REFERENCES user(id) ON DELETE CASCADE,
  code_hash TEXT NOT NULL,
  tries INTEGER NOT NULL DEFAULT 0,
  known INTEGER NOT NULL DEFAULT 0,
  expires_at INTEGER NOT NULL
);
CREATE INDEX password_request_user ON password_requests(user_id, expires_at);
CREATE INDEX password_request_expiry ON password_requests(expires_at);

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
-- Sessions that ran out are looked for every few minutes, and go.
CREATE INDEX session_expires ON session(expiresAt);

ALTER TABLE computers ADD COLUMN server_id TEXT;
ALTER TABLE computers ADD COLUMN local_app TEXT;
ALTER TABLE computers ADD COLUMN local_app_until INTEGER;
ALTER TABLE computers ADD COLUMN attached_device_id TEXT REFERENCES devices(id) ON DELETE SET NULL;
ALTER TABLE computers ADD COLUMN state TEXT NOT NULL DEFAULT 'active' CHECK (state IN ('active', 'waiting', 'rejoin'));
ALTER TABLE computers ADD COLUMN reserved_by TEXT;
ALTER TABLE computers ADD COLUMN reserved_session TEXT REFERENCES session(id) ON DELETE CASCADE;
CREATE INDEX computers_reserved_session ON computers(reserved_session) WHERE reserved_session IS NOT NULL;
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
CREATE TRIGGER trust_session_ended AFTER UPDATE OF asking_session ON trust_approvals
WHEN OLD.asking_session IS NOT NULL AND NEW.asking_session IS NULL AND NEW.active = 1
BEGIN
  UPDATE trust_approvals SET active = 0, state = 'cancelled', credential_hash = NULL WHERE id = NEW.id;
END;
CREATE TRIGGER trust_reservation_ended AFTER DELETE ON computers
BEGIN
  UPDATE trust_approvals SET active = 0, state = 'cancelled', credential_hash = NULL
    WHERE user_id = OLD.user_id AND active = 1 AND requester = 'computer:' || OLD.id;
END;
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

-- An account made with Google may be getting its first password. Both ways of
-- writing a password must move the version before another sign-in can finish.
CREATE TRIGGER trust_password_set AFTER INSERT ON account WHEN NEW.password IS NOT NULL
BEGIN
  UPDATE user SET password_version = password_version + 1 WHERE id = NEW.userId;
END;
CREATE TRIGGER trust_password_changed AFTER UPDATE OF password ON account
WHEN NEW.password IS NOT NULL AND NEW.password IS NOT OLD.password
BEGIN
  UPDATE user SET password_version = password_version + 1 WHERE id = NEW.userId;
END;
CREATE TRIGGER trust_password_cleanup AFTER UPDATE OF password_version ON user
WHEN NEW.password_version != OLD.password_version
BEGIN
  DELETE FROM trust_waits WHERE user_id = NEW.id;
  UPDATE trust_approvals SET active = 0, state = 'cancelled', credential_hash = NULL
    WHERE user_id = NEW.id AND active = 1;
  UPDATE trust_approvals SET requester = 'ended:' || id WHERE user_id = NEW.id AND requester LIKE 'session:%';
  DELETE FROM computers WHERE user_id = NEW.id AND state = 'waiting' AND reserved_by LIKE 'session:%';
  DELETE FROM trust_codes WHERE user_id = NEW.id;
  DELETE FROM password_requests WHERE user_id = NEW.id;
  -- One that was approved already would otherwise become a new session afterwards.
  DELETE FROM deviceCode WHERE userId = NEW.id;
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
