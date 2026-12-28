import { useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from "react";
import { useInstanceSettings, useUpdateInstanceSettings } from "../api/hooks";
import { useApi } from "../api/provider";
import { canChangeSettings } from "../api/serverInfo";
import type { InstanceSettings, InstanceSettingsUpdateParams, MaxRunsSource } from "../api/types";
import { refusalWords } from "./UpdatesCard";
import { SettingLine } from "./SettingLine";
import { Button, Input } from "./ui";

/** One run limit of the install as the card needs it. */
export interface RunLimit {
  value: number;
  defaultValue: number;
  min: number;
  max: number;
  source: MaxRunsSource;
}

interface RunLimitCardProps {
  /** The card's anchor; its test ids start with it. */
  id: string;
  title: string;
  label: string;
  /** What lowering or raising it does. */
  note: string;
  flag: string;
  variable: string;
  describe: (value: number) => string;
  read: (settings: InstanceSettings) => RunLimit;
  params: (value: number) => InstanceSettingsUpdateParams;
  /** What is used of the limit in effect, drawn under the editor. */
  usage?: (limit: number) => ReactNode;
}

/**
 * One install-wide run limit in Settings → General. It is read-only where `canChangeSettings` says
 * no, and when the server was started with the limit's flag or variable.
 */
export function RunLimitCard({
  id,
  title,
  label,
  note,
  flag,
  variable,
  describe,
  read,
  params,
  usage,
}: RunLimitCardProps) {
  const { connection, hosted, isRemote } = useApi();
  const settings = useInstanceSettings();
  const update = useUpdateInstanceSettings();
  const inputId = useId();
  const hintId = useId();
  const errorId = useId();
  const lock = useRef(false);
  const [draft, setDraft] = useState<string | null>(null);
  // A link to it opens it.
  const [open, setOpen] = useState(() => window.location.hash === `#${id}`);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);

  const current = settings.data ? read(settings.data) : undefined;
  useEffect(() => {
    setDraft(null);
    setProblem(null);
  }, [current?.value, current?.source]);

  const mayChange = canChangeSettings({ connection, hosted, isRemote });
  const overriddenBy =
    current?.source === "flag"
      ? `${flag} flag`
      : current?.source === "env"
        ? `${variable} environment variable`
        : null;
  const readOnly = !mayChange || overriddenBy !== null;
  const value = draft ?? (current ? String(current.value) : "");
  const isUnchanged = current !== undefined && value.trim() === String(current.value);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!current || readOnly || lock.current) return;

    const trimmed = value.trim();
    if (!/^\d+$/.test(trimmed)) {
      setProblem(
        `Enter a whole number from ${current.min} to ${current.max}.`,
      );
      return;
    }
    const parsed = Number(trimmed);
    if (
      !Number.isSafeInteger(parsed) ||
      parsed < current.min ||
      parsed > current.max
    ) {
      setProblem(
        `Enter a whole number from ${current.min} to ${current.max}.`,
      );
      return;
    }
    if (parsed === current.value) return;

    lock.current = true;
    setBusy(true);
    setProblem(null);
    try {
      await update.mutateAsync(params(parsed));
      setDraft(null);
    } catch (error) {
      setProblem(refusalWords(error));
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }

  const shownValue = current ? describe(current.value) : settings.isError ? "Could not read this setting." : "Loading…";
  return (
    <SettingLine
      id={id}
      testId={`${id}-card`}
      title={title}
      hint={current ? note : undefined}
      end={
        <>
          <span className="setting-value" data-testid={`${id}-value`}>{shownValue}</span>
          {current && !readOnly ? (
            <Button size="sm" aria-expanded={open} aria-label={open ? `Close ${title}` : `Change ${title}`} onClick={() => setOpen(!open)}>
              {open ? "Close" : "Change"}
            </Button>
          ) : null}
        </>
      }
    >
      {overriddenBy ? (
        <p className="setting-more" data-testid={`${id}-override`}>
          Overridden by the {overriddenBy} for this server process. The saved setting cannot be changed while this
          override is active.
        </p>
      ) : null}
      {current && !mayChange ? (
        <p className="setting-more" data-testid={`${id}-remote`}>Change this on the computer itself.</p>
      ) : null}
      {current && !readOnly && open ? (
        <div className="setting-more">
          <form onSubmit={(event) => void handleSubmit(event)} className="space-y-2.5" noValidate>
            <div className="space-y-1.5">
              <label htmlFor={inputId} className="block text-sm text-[var(--text)]">
                {label}
              </label>
              <div className="flex flex-wrap items-center gap-2">
                <Input
                  id={inputId}
                  type="number"
                  inputMode="numeric"
                  min={current.min}
                  max={current.max}
                  step={1}
                  value={value}
                  disabled={busy}
                  aria-invalid={problem ? true : undefined}
                  aria-describedby={problem ? `${hintId} ${errorId}` : hintId}
                  onChange={(event) => {
                    setDraft(event.target.value);
                    if (problem) setProblem(null);
                  }}
                  className="w-28"
                />
                <Button type="submit" variant="primary" size="sm" disabled={busy || isUnchanged}>
                  {busy ? "Saving…" : "Save"}
                </Button>
              </div>
            </div>
            <p id={hintId} className="text-xs text-[var(--text-secondary)]">
              Default is {current.defaultValue} ({current.min}–{current.max}).
            </p>
            {problem ? (
              <p
                id={errorId}
                role="alert"
                className="text-xs text-[var(--text)]"
                data-testid={`${id}-problem`}
              >
                {problem}
              </p>
            ) : null}
          </form>
          {usage ? usage(current.value) : null}
        </div>
      ) : null}
      {current && readOnly && usage ? <div className="setting-more">{usage(current.value)}</div> : null}
    </SettingLine>
  );
}
