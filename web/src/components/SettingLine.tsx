import { useId, type ReactNode } from "react";
import { InlineAlert } from "./ui";

/**
 * One setting as one line (plan/56 §2): what it is, what it does in a sentence, and its value or
 * switch at the end. Lines of one kind stand in one panel (`.settings-lines`).
 */
export function SettingLine({
  id,
  title,
  hint,
  error,
  testId,
  end,
  children,
}: {
  /** The anchor a link leads to. */
  id?: string;
  title: ReactNode;
  hint?: ReactNode;
  error?: string | null;
  testId?: string;
  end: ReactNode;
  /** Below the line, over its whole width. */
  children?: ReactNode;
}) {
  return (
    <div id={id} className="setting-line" data-testid={testId}>
      <div className="setting-row">
        <div className="setting-text">
          <h3>{title}</h3>
          {hint ? <p>{hint}</p> : null}
        </div>
        <div className="setting-end">{end}</div>
      </div>
      {error ? <InlineAlert className="text-sm">{error}</InlineAlert> : null}
      {children}
    </div>
  );
}

/** A setting that is on or off. The whole line is its label. */
export function SettingSwitch({
  id,
  anchor,
  label,
  hint,
  checked,
  disabled = false,
  error,
  testId,
  onChange,
  children,
}: {
  /** Of the switch itself. */
  id: string;
  anchor?: string;
  label: string;
  hint: ReactNode;
  /** Unset until the computer said. */
  checked: boolean | undefined;
  disabled?: boolean;
  error?: string | null;
  testId?: string;
  onChange: (next: boolean) => void;
  children?: ReactNode;
}) {
  const about = useId();
  return (
    <div id={anchor} className="setting-line" data-testid={testId}>
      <label className="line-switch setting-row" htmlFor={id}>
        <span className="setting-text">
          <b>{label}</b>
          <span id={about}>{hint}</span>
        </span>
        <input
          id={id}
          type="checkbox"
          role="switch"
          aria-label={label}
          aria-describedby={about}
          checked={checked ?? false}
          disabled={checked === undefined || disabled}
          onChange={(event) => onChange(event.target.checked)}
        />
        <span className="line-track" aria-hidden="true" />
      </label>
      {error ? <InlineAlert className="text-sm">{error}</InlineAlert> : null}
      {children}
    </div>
  );
}
