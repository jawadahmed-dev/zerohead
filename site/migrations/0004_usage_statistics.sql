-- Usage statistics of the app (worker/telemetry.js, plan/54): one row for each install and day it
-- sent its message. install_id is random and made on that computer. No IP address, name, title,
-- prompt or path is ever sent. Rows are deleted after 400 days.
CREATE TABLE app_daily (
  day TEXT NOT NULL,
  install_id TEXT NOT NULL,
  version TEXT NOT NULL,
  platform TEXT NOT NULL,
  country TEXT NOT NULL,
  opened INTEGER NOT NULL,
  companies INTEGER NOT NULL,
  agents INTEGER NOT NULL,
  asked INTEGER NOT NULL,
  runs INTEGER NOT NULL,
  runs_failed INTEGER NOT NULL,
  tools TEXT NOT NULL,
  features TEXT NOT NULL,
  PRIMARY KEY (day, install_id)
);
CREATE INDEX idx_app_daily_install ON app_daily (install_id, day);

-- What visitors press on the website, counted a day. No ID, cookie or IP address.
CREATE TABLE site_daily (
  day TEXT NOT NULL,
  event TEXT NOT NULL,
  country TEXT NOT NULL,
  count INTEGER NOT NULL DEFAULT 0 CHECK (count >= 0),
  PRIMARY KEY (day, event, country)
);
