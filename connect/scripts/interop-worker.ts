/** Test entry point only. No production setting can redirect Firebase requests. */
import { createApp, ComputerRelay, type Env } from "../src/index.js";

export { ComputerRelay };

export default {
  fetch(request: Request, env: Env & { STAND_IN: string }, ctx: ExecutionContext) {
    if (!/^http:\/\/127\.0\.0\.1:\d+$/.test(env.STAND_IN)) throw new Error("Missing local push service");
    return createApp({ pushFetch: (url, init) => {
      if (url === "https://oauth2.googleapis.com/token") return Promise.resolve(Response.json({ access_token: "fixture" }));
      if (url !== "https://fcm.googleapis.com/v1/projects/interop/messages:send") throw new Error("Unexpected push address");
      return fetch(`${env.STAND_IN}/messages`, init);
    } }).fetch(request, env, ctx);
  },
};
