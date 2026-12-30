# The device library (`connect/device/`)

This is the Node test peer for the relay, the vector generator and the Rust interoperability run. It implements [§9](../PROTOCOL.md) for an account from before trust lists. The shipping clients use Kotlin (`mobile/shared`). No part of this fixture is served to a browser.

## `DeviceClient`

`new DeviceClient(options)`

| Option | Meaning |
|---|---|
| `baseUrl` | The Connect service. |
| `keyStore` | A `MemoryKeyStore` for this test. Its P-256 ECDH private key is non-extractable. |
| `pins` | A `MemoryPinStore`, by default one per client. |
| `sessionToken` | Account session supplied by the fixture. |
| `fetch` | Replaces the global `fetch`. |
| `webSocket` | `(url) => WebSocket`. Default `new WebSocket(url)`, which in a browser authenticates with the session cookie. A Node client passes one that adds the bearer header: `(url) => new WebSocket(url, { headers: { authorization: "Bearer " + token } })`. |
| `connectTimeoutMs` | How long to wait for the relay socket to open. Default 15000. |

| Method | Does |
|---|---|
| `publicKey()` | The device's 65-byte public key. The key pair is created and saved on first use. |
| `register(name)` | `POST /v1/devices`. Returns the device record; keep its `id`. |
| `listComputers()` | `GET /v1/computers` for the signed-in account. |
| `setPushAddress(deviceId, fid)` | `PUT /v1/devices/:id/push-subscription`. The phone's keys go separately to the computer through the channel. |
| `fetchAccessPass(computerId, deviceId)` | `POST /v1/computers/:id/access-pass`. A pass lasts 60 seconds and the computer accepts it once. |
| `connect({ computerId, deviceId, accessPass? })` | Opens a channel. Fetches a pass unless one is given. |

A refused account call throws `DeviceRequestError` with the HTTP `status` and the service's error `code` (`plan_limit_exceeded`, `device_not_found`, `computer_not_found`, ...).

To write your own store, implement `KeyStore` (`load`, `save`) or `ComputerPinStore` (`get`, `pin`).

### The computer's key

The service tells the device the computer's public key next to each pass, outside the signed part. The library pins that key the first time a socket to that computer opens. Later, a pass that names another key is refused before anything is sent: `connect` rejects with `DeviceClosed` code `4400`, reason `computer_key_mismatch`. The pin cannot catch a wrong key on the very first connection.

## `DeviceChannel`

| Member | Does |
|---|---|
| `send(bytes)` | Encrypts and sends one message. Messages leave in the order `send` was called. A message over `MAX_PLAINTEXT_BYTES` (1,048,552) rejects with `RangeError` and the channel stays open. |
| `receive()` | Resolves with the next decrypted message, in order. Once the channel has ended and nothing is left to read, it rejects with the `DeviceClosed`. Messages that arrived before the other side closed are still delivered first. |
| `closed` | A promise that resolves once with a `DeviceClosed` (`code`, `reason`) when the channel ends for any reason. |
| `close()` | Ends the channel with code `1000`. |

`connect` resolves when the socket is open and the handshake has been sent. **The computer does not acknowledge the handshake.** If it refuses, the channel closes with `4400` or `4401` shortly afterwards, so watch `closed`. If the socket never opens, `connect` rejects with a `DeviceClosed`: `1006` when the service refused the upgrade or the network failed (a browser gives no more detail; `fetchAccessPass` fails with the reason), or the relay's own code such as `4002` when the computer is offline.

The library does not reconnect. Every `connect` needs a new pass.

### Close codes

`CloseCodes` and `CloseReasons` list every code of PROTOCOL.md §6.6.

Ended by the relay or the computer, reported unchanged:

| Code | Meaning |
|---|---|
| `1000` | Normal close |
| `4002` | The computer is offline, or its connection dropped |
| `4003` | The computer was unlinked from the account |
| `4004` | This device was removed from the account |
| `4005` | The computer opened a new relay connection; connect again |
| `4008` / `4009` / `4010` | Too many connections / rate limit / no free connection id |
| `4400` | The computer could not decrypt the handshake or a message |
| `4401` | The computer refused the access pass or this device. The reason says which: `device_refused` when the owner refused (or revoked) this device on the computer, so do not retry until it is allowed again; `unauthorized` for a pass, key or handshake it did not take, where a fresh pass may succeed |
| `1002` / `1003` / `1009` / `4001` | Reported if received; a correct device does not normally see them |
| `1006` | The socket dropped without a close frame. With reason `connect_timeout`: the socket did not open in time; nothing was sent and the computer's key was not remembered. With reason `send_failed`: the socket refused a write, so the channel was ended |

Ended by the library, which then discards the session keys and opens nothing more:

| What arrived | Code |
|---|---|
| A frame that is too short, has the wrong sequence number (replayed, skipped, reordered), or does not decrypt (altered, another protocol version) | `4400` |
| A frame over 1,048,576 bytes | `1009` |
| A text frame other than `ping` or `pong` | `1003` |
| A computer key that differs from the pin, or is not a P-256 point | `4400`, before any socket is opened |
| A computer frame after the one numbered `2^64 - 1`, or a `send` after the device's own frame numbered `2^53 - 1` | `4400` |

A browser cannot send close codes `1003` and `1009`, so for those two the socket is closed with `4400` and the reason `unsupported_data` or `message_too_big`. The application still gets `1003` or `1009`.

## Tests

`pnpm --dir connect test` runs the library's tests in Node (`connect/test/device/`): key handling, the committed vectors, message framing, every refusal and every close code. `protocol/vectors/device-session.json` was produced by this library and is also checked by the Rust client; regenerate it with `pnpm --dir connect run generate:device-vector`.

`pnpm --dir connect interop` runs the library against the real service and the real Rust client (see [../README.md](../README.md)).
