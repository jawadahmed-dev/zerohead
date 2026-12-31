-- Four direct downloads of 29 to 31 December 2026 were crawlers that called themselves a Mac, checked
-- against Cloudflare's request analytics: each fetched the files of every system within a minute.
UPDATE download_daily SET count = count - 1
WHERE kind = 'direct' AND platform = 'desktop-macos-aarch64' AND count > 0 AND (
  (day = '2026-12-29' AND version = '0.40.0' AND country = 'JP')
  OR (day = '2026-12-30' AND version = '0.41.0' AND country = 'SG')
  OR (day = '2026-12-31' AND version = '0.43.1' AND country IN ('BD', 'VN'))
);
DELETE FROM download_daily WHERE count = 0;
