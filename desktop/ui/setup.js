// Draws the view the app sends (src/view.rs) and sends back which button was pressed. Every text
// is set as text, never as HTML.

const invoke = window.__TAURI_INTERNALS__.invoke;
const at = (id) => document.getElementById(id);

// Lucide icons (ISC): circle, loader-circle, check, circle-alert, minus, triangle-alert.
const ICONS = {
  waiting: ["M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18"],
  doing: ["M21 12a9 9 0 1 1-6.219-8.56"],
  done: ["M20 6 9 17l-5-5"],
  asks: ["M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20", "M12 8v4", "M12 16h.01"],
  skipped: ["M5 12h14"],
  failed: [
    "m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3",
    "M12 9v4",
    "M12 17h.01",
  ],
};

function icon(state) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  for (const d of ICONS[state]) {
    const path = document.createElementNS("http://www.w3.org/2000/svg", "path");
    path.setAttribute("d", d);
    svg.append(path);
  }
  return svg;
}

function words(tag, name, text) {
  const element = document.createElement(tag);
  element.className = name;
  element.textContent = text;
  return element;
}

function say(id, text) {
  at(id).hidden = !text;
  if (at(id).textContent !== (text ?? "")) at(id).textContent = text ?? "";
}

let shown = null;

function draw(view) {
  const asked = JSON.stringify(view.actions) !== JSON.stringify(shown?.actions ?? []);
  const page = view.title !== shown?.title;
  document.title = view.title;
  document.body.classList.toggle("calm", view.calm);
  say("title", view.title);
  say("lead", view.lead);
  say("problem", view.problem);

  at("steps").hidden = view.steps.length === 0;
  at("steps").replaceChildren(
    ...view.steps.map((step) => {
      const line = document.createElement("li");
      line.dataset.state = step.state;
      line.append(icon(step.state), words("span", "name", step.name), words("span", "words", step.words));
      return line;
    }),
  );
  // A screen reader hears the step that changed, not the whole list again.
  const now = view.steps.findLast((step) => step.state !== "waiting");
  say("progress", now ? `${now.name}: ${now.words}` : "");

  at("details").hidden = !view.details;
  if (page || view.details !== shown?.details) at("details").open = false;
  at("raw").textContent = view.details ?? "";

  at("form").hidden = !view.field;
  at("label").textContent = view.field?.label ?? "";
  if (page) at("field").value = "";
  at("field").disabled = view.actions.length === 0;

  if (asked) {
    at("stub").replaceChildren(
      ...view.actions.map((action) => {
        const button = words("button", action.look, action.label);
        button.type = "button";
        button.addEventListener("click", () => act(action.id));
        return button;
      }),
    );
    at("stub").hidden = view.actions.length === 0;
    focus(view);
  }
  shown = view;
}

/** A question about removing starts on its way out, a form on its field, any other on what it offers. */
function focus(view) {
  const buttons = [...at("stub").children];
  if (buttons.length === 0) at("title").focus();
  else if (view.field) at("field").focus();
  else if (view.calm) buttons[0].focus();
  else (buttons.find((button) => button.className === "main") ?? buttons[0]).focus();
}

at("details").addEventListener("toggle", () => {
  if (at("details").open) at("raw").scrollIntoView({ block: "nearest" });
});

let sent = false;

/** One press is one answer. The next view brings new buttons. */
function act(id) {
  if (sent) return;
  sent = true;
  void invoke("setup_act", { id, value: at("field").value });
}

at("form").addEventListener("submit", (event) => {
  event.preventDefault();
  const main = shown?.actions.find((action) => action.look === "main");
  if (main) act(main.id);
});

for (let seen = 0; ; ) {
  const [number, view] = await invoke("setup_view", { seen });
  seen = number;
  sent = false;
  draw(view);
}
