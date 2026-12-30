# zerohead-presence

A small program that the desktop app starts when it needs a signature for the trust list (`connect/PROTOCOL.md` §17). It holds the approval key of this computer, and every use of the key needs the person.

| Computer | How the person says yes | Where the key is |
|---|---|---|
| Mac with a Secure Enclave | Touch ID, or the Mac's own password | In the chip. The file has an encrypted block that only this chip can use |
| Windows with Hello | Face, finger or PIN | In the file, encrypted for a key of Windows Hello (RSA-OAEP, or PKCS#1 v1.5 where it does not take that) |
| Everything else | An approval password | In the file, encrypted with a key made from the password (Argon2id, 256 MiB, 4 passes) |

`src/enclave.rs` and `src/hello.rs` say why it is done this way, with links to Apple's and Microsoft's pages, and what is not documented there.

## What it stops, and what not

AI agents run commands as the same user on the same computer. They can read every file of this user, start every program, look at the screen, and on Linux and Windows also into the desktop app itself.

**It stops**

- Copying the key: what lies in the file is of no use without the chip, Windows Hello or the password.
- Using the key silently, also for a program that has read this code and every file. Each use needs a new yes, and one yes covers one request (at most eight entries). **No key stays unlocked between two requests.**
- Signing anything else with it through this program. Every message is read as an entry of the trust list, signed by this key, before anyone is asked. An entry for the recovery key is refused.
- A wrong story about it, through this program: the words in the question of the Mac and of Windows Hello are made here from what the entries do. The caller cannot choose them.

**It does not stop**

- A program that shows a question of its own. It can ask Hello or the chip directly with what is in the file, and then with words of its choice. The person sees a real prompt. **So: say no to a prompt that you did not cause.**
- A program that looks into the app. The app is a Java program, and another program of the same user can read its memory and use its end of the pipes to this one. While a person types an approval password, it can be read there or from the keyboard. With Hello and on a Mac the app never has the private key, but such a program can change what the app asks for. Some changes look the same in the question.
- A program that changes the app or this program, which lie in folders of this user.
- A program that reads this program's memory during an approval. With Hello and with a password the key is there for a moment, and then wiped as far as a program can: a value that was moved may leave a copy behind until the program ends, which it does right after. On Linux other programs of the same user cannot read it (`PR_SET_DUMPABLE`), which does not help the app at the other end. On a Mac the key is never in memory.
- Guessing an approval password with a copy of the file. The growing wait is only in this program, and an older copy of the file starts it again. Someone who guesses elsewhere is slowed down by Argon2id alone, about a second and 256 MiB for each try, so a weak password falls.
- Using an old copy after a password change. The new password locks the same key. Someone with the old file and password can still approve devices. To end that access, remove this computer from your account and add it again.
- Destroying the key. A program of this user can delete the file or the key of Hello. Nothing is given away, and the computer has to be let in again.
- Administrators, and whoever controls the system. **Windows Hello also works without a TPM.** Its keys are then only software, and an administrator or whoever has the disk may get further.

Approving on a phone stays the safer place. An AI model has reviewed this, and nobody who works in this field.

**What the question cannot say.** It shows a name, not a key, so two keys under the same name look alike. When a device is removed or gains or loses the right to approve others, the entry has only its ID. The app's own page says which device. A computer with an epoch above one can replace another computer. The question says what that would mean, because only the full list tells whether it does.

**When the key is gone.** Windows Hello was reset (the PIN was removed or forgotten, or the TPM cleared), or the file is lost or comes from another computer. Then nothing brings the key back. The person signs out and in again and is let in by another device that may approve, or with the recovery code.

## A new key and its first signature

A device that starts a new list signs its first entry right after its key is made. `create` takes what the entry says (`start`), makes the key, puts it into the entry, signs it and forgets the key, all in one request.

Windows Hello asks twice at setup, whether this device starts a list or joins one: once to make the key and once to check it opens. A silent opening must fail. Then the ordinary opening must give back the exact bytes that were wrapped, before the program asks for a recovery key, signs or writes a file. The check can repeat with the second padding. A no or a lock stops setup. If neither padding works, or a Mac cannot sign the first entry, the app offers an approval password.

One thing in the entry cannot be there before: the recovery key is made for this very key (`connect/PROTOCOL.md` §17.4). So the program says which key it made, `{"need":"recovery_key"}`, and the app sends the recovery key in a line of its own. The new key is only in memory then, or in the chip, and nothing was written. An empty line, something that is no point, or a closed pipe ends it without a key. A program that gets a line of its own into the pipe at that moment can change the recovery key of this one entry and nothing else, and the app refuses an entry that has another one than it sent.

It was done differently at first: the program stayed for two minutes with the key open and signed one more request. On Linux another program could have opened the app's end of the pipe under `/proc/<app>/fd` in that time and sent a request of its own, which nobody would have been asked about. A shorter time would only have made that harder.

A device that joins a list that is there signs nothing, so its app sends no `start`.

## The protocol

One JSON object on a line on stdin, one on stdout. Nothing is in arguments or the environment. Bytes are base64url without padding, and `id` comes back in the answer. `file` is an absolute path that the app chooses. The program keeps it for this user alone and locks `<file>.lock` while it changes it. A link in the place of either is refused. It ends when stdin does.

```text
{"id":1,"command":"status","file":"…"}
{"id":1,"outcome":"ok","ways":["windows_hello","password"],
 "key":{"public_key":"…","way":"password","ready":true,"wait_seconds":0,"problem":null}}

{"id":2,"command":"create","file":"…","way":"system","window":1234,
 "start":{"at":1798531200000,"account_id":"…","service":"…","name":"Desk","platform":"windows","agree_key":"…"}}
{"id":2,"need":"recovery_key","public_key":"…"}
…
{"id":2,"outcome":"ok","public_key":"…","way":"windows_hello","entry":"…"}

{"id":3,"command":"sign","file":"…","public_key":"…","messages":["…"],"window":1234}
{"id":3,"outcome":"ok","signatures":["…"]}

{"id":4,"command":"change_password","file":"…","public_key":"…"}
{"id":4,"need":"passwords"}
…
{"id":4,"outcome":"ok"}

{"id":5,"command":"forget","file":"…"}
{"id":5,"outcome":"ok"}
```

- `status` asks nobody. `ways` is what a new key can use, best first: `touch_id`, `mac_password`, `windows_hello`, `password`. `key` is null when there is none. Its `way` is how that key asks, `ready` whether the computer can ask so now, and `problem` why it never will again.
- `create` takes `"way": "system"` or `"password"`. It never replaces a key. `start` and `entry`, the whole signed entry, are only there for a new list. Nothing is written before it is signed.
- `sign` asks once for up to eight messages. Each is what `Entry::message` of `crates/trust` gives. `public_key` is the key the app expects. `window` is the handle of the app's window on Windows.
- For a password the program answers `{"id":3,"need":"password"}`. The next line is the password itself and not JSON, at most 1024 bytes. An empty line is a no. A new one has at least 10 characters.
- `change_password` locks the same key with another password. The next line has both, the one of now and the new one, each as base64url with one space between them. They come together, because between two lines another program could send a new password of its own. A wrong one counts as it does for `sign`. A key of the chip or of Windows Hello has no password, so there it is a `bad_request`.
- For the recovery key of a first entry the next line is that key, 65 bytes as base64url and not JSON. Spaces in front of it mean nothing: the app writes them over a password that it sent before. An empty line is a no.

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

These need a person, and have not been run yet. Each says what the system answered at every step and ends with one line that says what this computer can do. What they write has no secrets in it, so all of it can be sent on. They say when to answer yes and when no.

- **Windows with Hello:** `cargo test -p zerohead-presence -- --ignored --nocapture windows_hello_asks`. Expect four questions when the first padding works: yes to making the key, checking it and signing two messages together, then cancel the last one. The last line is "This PC: Windows Hello works with OAEP", "works with PKCS#1 v1.5" or "does not work, because …". Where it does not work, the app offers the approval password, and the test tries each way by hand to show why.
- **A Mac with a Secure Enclave**, in Terminal and not over SSH: `cargo test -p zerohead-presence -- --ignored --nocapture this_mac_asks`. Two questions when all goes well, and it asks how many you saw. The last line begins with "This Mac:". Once more with the lid closed, where it asks for the password.

How long a password takes here (about a second on a PC of 2026): `cargo test --release -p zerohead-presence -- --ignored --nocapture strong`.
