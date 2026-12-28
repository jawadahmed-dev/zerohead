// Waits until the desktop app has set itself up, and checks that the server knows it. The installer
// tests run it after they started the installed app on a computer without zerohead.
//
//   node scripts/test-desktop-signed-in.mjs <the app's own data folder> <port>
//
// The app is set up when its device.json says that its page has the credential too ("delivered"). Then
// the server must accept that credential and list exactly one device, called "Desktop app". Prints no
// token. Needs Node 22 or newer.
import { readFile } from 'node:fs/promises'
import { join } from 'node:path'

const [folder, port] = process.argv.slice(2)
const fail = words => {
  console.log(`FAIL ${words}`)
  process.exit(1)
}
const read = async () => {
  try {
    return JSON.parse(await readFile(join(folder, 'device.json'), 'utf8'))
  } catch {
    return null
  }
}
let device = null
for (let tries = 0; tries < 180 && !device?.delivered; tries++) {
  await new Promise(done => setTimeout(done, 1000))
  device = await read()
}
if (!device) fail('the app has no device.json after three minutes')
if (!device.delivered) fail('the app is paired, but its page did not take the sign-in')
if (device.address !== `http://localhost:${port}`) fail(`the app signed in at ${device.address}`)

const socket = new WebSocket(`ws://localhost:${port}/ws`)
const waiting = new Map()
socket.onmessage = event => {
  const frame = JSON.parse(event.data)
  waiting.get(frame.id)?.(frame)
}
socket.onerror = () => fail('the server refused the connection')
setTimeout(() => fail('the server did not answer'), 20000).unref()
await new Promise(open => { socket.onopen = open })
const call = async (id, method, params) => {
  const answer = new Promise(done => waiting.set(id, done))
  socket.send(JSON.stringify({ id, method, params }))
  const frame = await answer
  if (!frame.ok) fail(`${method}: ${frame.error?.message}`)
  return frame.result
}
await call('1', 'auth.login', { token: device.token })
const { devices } = await call('2', 'devices.list', {})
const names = devices.map(one => one.name)
if (devices.length !== 1 || devices[0].id !== device.device_id || !names[0].startsWith('Desktop app')) {
  fail(`the server lists ${JSON.stringify(names)}`)
}
console.log(`PASS the app set up zerohead and is signed in, as "${names[0]}"`)
process.exit(0)
