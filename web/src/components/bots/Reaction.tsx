import * as DropdownMenu from "@radix-ui/react-dropdown-menu";
import { SmilePlus } from "lucide-react";

/** What can be put on a reply, with the words a screen reader says. */
const EMOJIS: readonly (readonly [emoji: string, name: string])[] = [
  ["👍", "Thumbs up"],
  ["❤️", "Heart"],
  ["😂", "Laughing"],
  ["🎉", "Party"],
  ["🤔", "Thinking"],
  ["👎", "Thumbs down"],
  ["🙏", "Thank you"],
  ["👏", "Clapping"],
  ["🔥", "Fire"],
  ["👀", "Looking"],
  ["😮", "Surprised"],
  ["😢", "Sad"],
];

/** The button under a reply that puts an emoji on it. */
export function ReactMenu({ bot, current, onReact }: { bot: string; current?: string; onReact: (emoji?: string) => void }) {
  return (
    <DropdownMenu.Root modal={false}>
      <DropdownMenu.Trigger asChild>
        <button type="button" className="bot-square chat-more" aria-label="React to this message">
          <SmilePlus className="icon" aria-hidden="true" />
        </button>
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content className="menu chat-emojis" align="start" sideOffset={6} collisionPadding={8}>
          <div className="chat-emoji-grid">
            {EMOJIS.map(([emoji, name]) => (
              <DropdownMenu.Item
                key={emoji}
                className="menu-item"
                data-current={emoji === current || undefined}
                aria-label={emoji === current ? `${name}, chosen` : name}
                onSelect={() => onReact(emoji === current ? undefined : emoji)}
              >
                {emoji}
              </DropdownMenu.Item>
            ))}
          </div>
          <p className="chat-small">{bot} sees it with your next message.</p>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}

/** The emoji that is on a message. The owner's own is pressed to take it away. */
export function Reaction({ emoji, by, onRemove }: { emoji: string; by: string; onRemove?: () => void }) {
  if (onRemove) {
    return (
      <button type="button" className="chat-reaction" aria-label={`You reacted with ${emoji}. Remove it`} title="Remove" onClick={onRemove}>
        {emoji}
      </button>
    );
  }
  return (
    <span className="chat-reaction" title={`${by} reacted`}>
      <span className="sr-only">{by} reacted with </span>
      {emoji}
    </span>
  );
}
