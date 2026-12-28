import { Link } from "react-router";
import { useUsageWindows } from "../api/hooks";
import { windowsLeft } from "../lib/governance";
import { useNow } from "../lib/useNow";

/**
 * Settings: what is left of each subscription (plan/56 §2). Only of a tool that reports it: the
 * others have no line, because nobody knows.
 */
export function SubscriptionsCard() {
  const windows = useUsageWindows().data ?? [];
  const now = useNow(true, 30_000);
  const tools = windowsLeft(windows, now);
  if (tools.length === 0) return null;
  return (
    <section id="subscriptions" className="settings-group" aria-labelledby="settings-group-subscriptions" data-testid="subscriptions-card">
      <h2 id="settings-group-subscriptions" className="settings-group-label">Subscriptions</h2>
      <div className="settings-lines">
        {tools.map(({ adapter, name, windows: parts }) => (
          <div key={adapter} className="setting-line subscription">
            <h3>{name}</h3>
            <ul>
              {parts.map(({ label, left, until }) => (
                <li key={label}>
                  <span>{left > 0 ? `${left}% left` : "Used up"} until {until}</span>
                  <progress aria-label={`${name}, left until ${until}`} max={100} value={left} />
                </li>
              ))}
            </ul>
          </div>
        ))}
        <p className="settings-lines-note">
          As each tool last said it. <Link to="/usage">All of it</Link>
        </p>
      </div>
    </section>
  );
}
