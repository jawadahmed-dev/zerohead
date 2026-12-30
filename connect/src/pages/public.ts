import { ConnectError, errorResponse } from "../errors.js";

export const HSTS = "max-age=31536000";

// These are the old router's entry points. A memory page can end in .md. Never
// use Accept or Sec-Fetch-Mode alone: even an asset or an API can be navigated to.
const oldPage = /^\/(?:index\.html|(?:pair|inbox|skills|chat|chats|assistants|tasks|agents|runs|graph|views|library|media|projects|routines|activity|settings|memory|approvals|connectors|budgets|usage)(?:\/.*)?)?$/;

const download = `<h1>zerohead has a new app</h1>
<p>Update zerohead on your computer, then sign in to the app.</p>
<a href="https://zerohead.app/docs/get-started/install">Download zerohead</a>`;

const question = `<h1>Email me news about zerohead?</h1>
<p role="status">You can unsubscribe in any email.</p>
<button type="button" hidden>Yes, email me news</button>
<noscript>Turn on JavaScript to confirm your choice.</noscript>`;

// Keep the fragment out of requests and history. A mail scanner that opens
// the link must never opt somebody in, even if it runs scripts.
const confirm = `
const statusLine = document.querySelector('[role=status]');
const button = document.querySelector('button');
const invalid = 'This link no longer works. Ask for another in the app.';
let visit = 0;
function openLink() {
  const current = ++visit;
  const token = new URLSearchParams(location.hash.slice(1)).get('t');
  history.replaceState(null, '', location.pathname);
  button.hidden = true;
  button.onclick = null;
  if (!token || !/^[a-zA-Z0-9_-]{43}$/.test(token)) {
    statusLine.textContent = invalid;
    return;
  }
  statusLine.textContent = 'You can unsubscribe in any email.';
  button.disabled = false;
  button.hidden = false;
  button.onclick = async () => {
    if (button.disabled) return;
    button.disabled = true;
    try {
      const response = await fetch('/v1/marketing/confirm', {
        method: 'POST', credentials: 'omit', redirect: 'error',
        headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({token})
      });
      if (!response.ok) throw new Error();
      const { result } = await response.json();
      if (current !== visit) return;
      statusLine.textContent = result === 'confirmed' ? 'You’ll get news about zerohead by email.'
        : result === 'already_confirmed' ? 'You already confirmed this address.'
        : result === 'expired' ? 'This link expired. Ask for another in the app.' : invalid;
      button.hidden = true;
      button.onclick = null;
    } catch {
      if (current !== visit) return;
      statusLine.textContent = 'We couldn’t confirm your choice. Try again.';
      button.disabled = false;
    }
  };
}
addEventListener('hashchange', openLink);
openLink();`;

const style = `body{font:1rem/1.5 system-ui;margin:4rem auto;padding:0 1.5rem;max-width:32rem}h1{font-size:1.5rem}button,a{font:inherit;padding-block:.75rem;cursor:pointer}a{display:inline-block}`;

async function hash(source: string) {
  const bytes = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(source));
  return `'sha256-${btoa(String.fromCharCode(...new Uint8Array(bytes)))}'`;
}

// Skip the waiting phase even with an installed window open. Reload only
// clients of this registration. Leave drafts, keys, cookies and IDB alone.
const retire = `async function dropCache() {
  await Promise.allSettled((await caches.keys()).map(name => caches.delete(name)));
}
self.addEventListener('install', event => event.waitUntil(Promise.all([self.skipWaiting(), dropCache()])));
self.addEventListener('activate', event => event.waitUntil((async () => {
  const windows = await self.clients.matchAll({type:'window', includeUncontrolled:true});
  await dropCache();
  await self.registration.unregister();
  const old = windows.filter(client => ${oldPage}.test(new URL(client.url).pathname));
  await Promise.allSettled(old.map(client => client.navigate(client.url)));
})()));`;

export async function publicPage(request: Request, origin: string): Promise<Response> {
  const { pathname } = new URL(request.url);
  const email = /^\/confirm-email\/?$/.test(pathname);
  const worker = pathname === "/sw.js";
  const headers = new Headers({
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "no-referrer",
    "X-Frame-Options": "DENY",
    "Permissions-Policy": "camera=(), microphone=(), geolocation=(), payment=(), usb=()",
    "Cross-Origin-Opener-Policy": "same-origin",
    "Cross-Origin-Resource-Policy": "same-origin",
    ...(origin.startsWith("https:") ? { "Strict-Transport-Security": HSTS } : {}),
  });
  let policy = "default-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'; object-src 'none'";
  if (!worker && !email && !oldPage.test(pathname)) {
    const missing = errorResponse(new ConnectError(404, "not_found", "Not found"));
    headers.set("Content-Security-Policy", policy);
    headers.forEach((value, key) => missing.headers.set(key, value));
    return missing;
  }
  if (request.method !== "GET" && request.method !== "HEAD") {
    return errorResponse(new ConnectError(405, "method_not_allowed", "Method not allowed"));
  }
  if (!worker) policy += `; style-src ${await hash(style)}`;
  if (email) policy += `; script-src ${await hash(confirm)}; connect-src 'self'`;
  headers.set("Content-Security-Policy", policy);
  headers.set("Content-Type", `${worker ? "text/javascript" : "text/html"}; charset=utf-8`);
  const page = `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><meta name="color-scheme" content="light dark"><title>zerohead</title><style>${style}</style><main>${email ? question : download}</main>${email ? `<script>${confirm}</script>` : ""}</html>`;
  return new Response(request.method === "HEAD" ? null : worker ? retire : page, { headers });
}
