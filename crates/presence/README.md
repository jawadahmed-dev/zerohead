# zerohead-presence

A small program that the desktop app starts when it needs a signature for the trust list (`connect/PROTOCOL.md` §17). It holds the approval key of this computer, and every use of the key needs the person.

| Computer | How the person says yes | Where the key is |
|---|---|---|
| Mac with a Secure Enclave | Touch ID, or the Mac's own password | In the chip. The file has an encrypted block that only this chip can use |
| Windows with Hello | Face, finger or PIN | In the file, encrypted with a key made from a Hello signature |
| Everything else | An approval password | In the file, encrypted with a key made from the password (Argon2id, 256 MiB, 4 passes) |

`src/enclave.rs` and `src/hello.rs` say why it is done this way, with links to Apple's and Microsoft's pages.

## What it stops, and what not

AI agents run commands as the same user on the same computer. They can read every file of this user, start every program and look at the screen.

**It stops**

- Copying the key: what lies in the file is of no use without the chip, Windows Hello or the password.
- Using the key silently, also for a program that has read this code and every file. Each use needs a new yes. One yes covers the messages of one request (at most eight), and nothing after it. The one exception: making a key is a yes for its first signature too, within two minutes and in the same process.
- Signing anything else with it through this program: a message that is not an entry of the trust list is refused before anyone is asked.

**It does not stop**

- A program that shows a question of its own. It can start this program, or ask Hello or the chip directly with what is in the file. The person sees a real prompt. On a Mac it names the program that asks and shows words of that program's choice. Windows Hello shows neither who asks nor why. **So: say no to a prompt that you did not cause.**
- A program that changes the app, this program or what they show, or that reads the keyboard while an approval password is typed.
- A program that reads this program's memory during an approval. With Hello and with a password the key is there for a moment (a new one for up to two minutes), and then wiped as far as a program can: a value that was moved may leave a copy behind until the program ends, which it does right after. On Linux other programs of the same user cannot read it (`PR_SET_DUMPABLE`). On a Mac the key is never in memory.
- Guessing an approval password with a copy of the file. The growing wait is only in this program. Someone who guesses elsewhere is slowed down by Argon2id alone, about a second and 256 MiB for each try, so a weak password falls.
- Destroying the key. A program of this user can delete the file or the Hello credential. Nothing is given away, and the computer has to be let in again.
- Administrators, and whoever controls the system.

Approving on a phone stays the safer place. **Nobody who works in this field has reviewed this.**

**When the key is gone.** Windows Hello was reset (the PIN was removed or forgotten, or the TPM cleared), or the file is lost or comes from another computer. Then nothing brings the key back. The person signs out and in again and is let in by another device that may approve, or with the recovery code.

## The protocol

One JSON object on a line on stdin, one on stdout. Nothing is in arguments or the environment. Bytes are base64url without padding, and `id` comes back in the answer. `file` is an absolute path that the app chooses. The program keeps it for this user alone and locks `<file>.lock` while it changes it. It ends when stdin does.

```text
{"id":1,"command":"status","file":"…"}
{"id":1,"outcome":"ok","ways":["windows_hello","password"],
 "key":{"public_key":"…","way":"password","ready":true,"wait_seconds":0,"problem":null}}

{"id":2,"command":"create","file":"…","way":"system","window":1234,"sign_once":true}
{"id":2,"outcome":"ok","public_key":"…","way":"windows_hello","sign_once":true}

{"id":3,"command":"sign","file":"…","public_key":"…","reason":"approve Laptop","messages":["…"],"window":1234}
{"id":3,"outcome":"ok","signatures":["…"]}

{"id":4,"command":"forget","file":"…"}
{"id":4,"outcome":"ok"}
```

- `status` asks nobody. `ways` is what a new key can use, best first: `touch_id`, `mac_password`, `windows_hello`, `password`. `key` is null when there is none. Its `way` is how that key asks, `ready` whether the computer can ask so now, and `problem` why it never will again.
- `create` takes `"way": "system"` or `"password"`. It never replaces a key. With `"sign_once": true` the very next request may sign with the new key without a second question, for two minutes and only while this process runs. The answer says `sign_once` when that is so. The chip of a Mac always asks. **Windows Hello asks twice**: once to make its credential, and once to try that it signs in the way that is needed.
- `sign` asks once for up to eight messages. Each is what `Entry::message` of `crates/trust` gives. `public_key` is the key the app expects. `reason` ends the sentence "zerohead is trying to …" on a Mac and is not shown on Windows. `window` is the handle of the app's window on Windows.
- For a password the program answers `{"id":3,"need":"password"}`. The next line is the password itself and not JSON, at most 1024 bytes. An empty line is a no. A new one has at least 10 characters.

| `outcome` | |
|---|---|
| `ok` | |
| `cancelled` | The person said no |
| `unavailable` | This computer cannot ask in this way, at least not now |
| `wrong_password` | With `wait_seconds`, 0 for the first four |
| `locked` | Too many wrong tries. `wait_seconds` is missing when the system locked itself |
| `failed` | With `detail`: `gone`, `damaged`, `missing`, `other_key`, `exists`, `bad_password`, `bad_request`, `file` or `system` |

## Building and trying it

`cargo test -p zerohead-presence` shows no prompt on any system. A Mac needs Xcode's command line tools, because the part for the chip is Swift (`build.rs`).

These need a person, and have not been run yet:

- **Windows with Hello:** `cargo test -p zerohead-presence -- --ignored --nocapture windows_hello_asks`. Say yes three times and close the fourth. It fails at `create` with `Unavailable` if Hello does not sign with PKCS1-v1_5.
- **A Mac with a Secure Enclave**, in Terminal and not over SSH: `cargo test -p zerohead-presence -- --ignored --nocapture this_mac_asks`. Say yes once, then cancel once. If it asks twice for the first two messages, one yes is not enough for several entries.

How long a password takes here (about a second on a PC of 2026): `cargo test --release -p zerohead-presence -- --ignored --nocapture strong`.
