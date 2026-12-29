import { useId, useRef, useState, type FormEvent } from "react";
import { useCancelHarnessSignIn, useGiveHarnessCode, useStartHarnessSignIn } from "../../api/hooks";
import type { HarnessInfo } from "../../api/types";
import { formatErrorMessage } from "../../lib/errors";
import { signInAdvice } from "../../lib/harness";
import { CopyCommand } from "../CopyCommand";
import { PageLink } from "../connectors/signIn/SignInSheet";

/**
 * Signing in to an agent tool, on its row and in the first start. The tool on the computer gives a
 * page to sign in on, which can be opened on any device. Every state comes from the computer, so it
 * goes on after a reload and on another device.
 */
export function ToolSignIn({ info }: { info: HarnessInfo }) {
  const id = useId();
  const start = useStartHarnessSignIn();
  const give = useGiveHarnessCode();
  const cancel = useCancelHarnessSignIn();
  const [code, setCode] = useState("");
  const [error, setError] = useState<string | null>(null);
  // A second press can come before the screen shows what the first one did.
  const sending = useRef(false);
  const { harness, label, signing_in: going } = info;
  const signedOut = info.check?.sign_in === "not_signed_in";
  // The newer tools often cannot say it, and still have a sign-in to offer.
  const unsure = info.can_sign_in && harness.startsWith("acp_") && info.check?.sign_in === "unknown";
  if (!going && !signedOut && !unsure) return null;
  if (!info.can_sign_in) {
    const advice = signInAdvice(info);
    return advice ? <p className="tool-note" role="status">{advice}</p> : null;
  }
  const busy = start.isPending || give.isPending || cancel.isPending;

  async function act(work: () => Promise<unknown>) {
    if (sending.current) return;
    sending.current = true;
    setError(null);
    try {
      await work();
    } catch (err) {
      setError(formatErrorMessage(err, "That did not work. Try again."));
    } finally {
      // One turn later the answer is drawn, and this button is gone or means the next try.
      setTimeout(() => { sending.current = false; });
    }
  }

  function giveCode(event: FormEvent) {
    event.preventDefault();
    const text = code.trim();
    if (!text || busy) return;
    setCode("");
    void act(() => give.mutateAsync({ harness, code: text }));
  }

  const begin = () => void act(() => start.mutateAsync({ harness }));
  const stop = (
    <button type="button" className="btn btn-plain" disabled={busy} onClick={() => void act(() => cancel.mutateAsync({ harness }))}>
      Cancel
    </button>
  );
  const state = going?.state;

  return (
    <div className="tool-sign-in" data-testid="tool-sign-in" data-state={state ?? "signed_out"}>
      {!going || state === "failed" ? (
        <div className="tool-ask">
          <p role={state === "failed" ? "alert" : undefined}>
            {going?.error ??
              (unsure
                ? `${label} cannot say whether it is signed in. Sign in if you never did.`
                : `${label} is not signed in, so your bots cannot answer with it yet.`)}
          </p>
          <button type="button" className="btn btn-main" disabled={busy} onClick={begin}>
            {state === "failed" ? "Try again" : `Sign in to ${label}`}
          </button>
        </div>
      ) : state === "waiting" && going.url ? (
        <>
          {going.code ? (
            <>
              <p className="tool-note">Open the page, sign in, and type this code there:</p>
              <CopyCommand command={going.code} label={`Code for ${label}`} />
            </>
          ) : (
            <p className="tool-note">Open the page and sign in with your account.</p>
          )}
          <div className="tool-asks">
            <PageLink url={going.url} main>Open the sign-in page</PageLink>
            {stop}
          </div>
          {going.takes_code ? (
            <form className="tool-path-form" onSubmit={giveCode}>
              <label htmlFor={`${id}-code`}>
                If the page shows a code, paste it here.
                <input
                  id={`${id}-code`}
                  className="tool-field"
                  value={code}
                  onChange={(event) => setCode(event.target.value)}
                  autoComplete="off"
                  autoCapitalize="off"
                  spellCheck={false}
                />
              </label>
              <button type="submit" className="btn" disabled={busy || code.trim() === ""}>Continue</button>
            </form>
          ) : null}
          <p className="tool-note" role="status">This changes by itself when you are signed in.</p>
        </>
      ) : (
        <div className="tool-ask">
          <p role="status">{state === "waiting" && going.on_computer
            ? `${label} opened its sign-in page in the browser of the computer zerohead runs on. Sign in there.`
            : state === "finishing" ? "Checking the sign-in…" : `Getting the sign-in page of ${label}…`}</p>
          {stop}
        </div>
      )}
      {error ? <p className="tool-note" role="alert">{error}</p> : null}
    </div>
  );
}
