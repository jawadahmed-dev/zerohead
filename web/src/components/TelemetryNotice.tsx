import { useEffect, useRef } from "react";
import { ChartNoAxesColumn } from "lucide-react";
import { Link } from "react-router";
import { useTelemetryStatus, useUpdateTelemetry } from "../api/hooks";
import { useApi } from "../api/provider";
import { canChangeSettings } from "../api/serverInfo";
import { TELEMETRY_PATH } from "../lib/settings";
import { Button } from "./ui";

/**
 * Says once that this computer sends usage statistics, with the way out (`plan/54`). The computer
 * sends nothing before this line was on a screen, which is why showing it is reported.
 */
export function TelemetryNotice() {
  const { connection, hosted, isRemote } = useApi();
  const status = useTelemetryStatus();
  const update = useUpdateTelemetry();
  const reported = useRef(false);
  const shown = Boolean(status.data?.notice) && canChangeSettings({ connection, hosted, isRemote });
  const { mutate } = update;

  useEffect(() => {
    if (!shown) return;
    // A tab in the background has shown nobody anything.
    const report = () => {
      if (reported.current || document.visibilityState !== "visible") return;
      reported.current = true;
      mutate({ notice: "shown" });
    };
    report();
    document.addEventListener("visibilitychange", report);
    return () => document.removeEventListener("visibilitychange", report);
  }, [shown, mutate]);

  if (!shown) return null;
  return (
    <div
      role="status"
      data-testid="telemetry-notice"
      className="border-b border-[var(--border)] bg-[var(--surface-subtle)] text-xs text-[var(--text)]"
    >
      <div className="flex flex-wrap items-center justify-between gap-2 px-4 py-2">
        <div className="flex min-w-0 flex-1 basis-72 items-center gap-2">
          <ChartNoAxesColumn className="h-4 w-4 shrink-0 text-[var(--text-secondary)]" aria-hidden="true" />
          <span>
            zerohead sends usage statistics once a day: counts and a random ID, never your names, messages or
            files.{" "}
            <Link to={TELEMETRY_PATH} className="underline">
              See what is sent
            </Link>
          </span>
        </div>
        <div className="flex items-center gap-1.5">
          <Button size="sm" variant="secondary" disabled={update.isPending} onClick={() => mutate({ enabled: false })}>
            Turn off
          </Button>
          <Button size="sm" variant="secondary" disabled={update.isPending} onClick={() => mutate({ notice: "closed" })}>
            OK
          </Button>
        </div>
      </div>
      {update.isError ? (
        <p role="alert" className="px-4 pb-2">
          That did not work. Try again.
        </p>
      ) : null}
    </div>
  );
}
