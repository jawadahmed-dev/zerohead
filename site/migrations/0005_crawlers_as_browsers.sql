-- Corrects the direct downloads of 28 and 29 December 2026, checked against Cloudflare's request
-- analytics. Every one from outside Malaysia was a crawler that called itself a browser (an iPhone
-- that fetched Linux packages, one address that fetched all six files in seven seconds).
DELETE FROM download_daily
WHERE kind = 'direct' AND day IN ('2026-12-28', '2026-12-29') AND country <> 'MY'
  AND ((platform LIKE 'desktop-%' AND version IN ('0.37.0', '0.38.0', '0.39.0', '0.40.0'))
    OR (platform = 'android' AND version IN ('0.1.0', '0.1.1')));

-- One press each, counted twice because the browser asked for the file twice.
UPDATE download_daily SET count = count - 1
WHERE kind = 'direct' AND country = 'MY' AND platform = 'desktop-windows-x86_64' AND count > 1
  AND ((day = '2026-12-28' AND version = '0.37.0') OR (day = '2026-12-29' AND version = '0.38.0'));

-- A script of ours that said only "Mozilla/5.0".
UPDATE download_daily SET count = count - 1
WHERE kind = 'direct' AND country = 'MY' AND platform = 'android' AND day = '2026-12-28' AND version = '0.1.1' AND count > 0;
DELETE FROM download_daily WHERE count = 0;
