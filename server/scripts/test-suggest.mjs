// Sends a sample conversation to the local Worker and prints the suggestions.
// Usage: npm run dev (in another terminal), then npm run test:suggest
import { readFileSync } from "node:fs";

const vars = Object.fromEntries(
  readFileSync(new URL("../.dev.vars", import.meta.url), "utf8")
    .split("\n")
    .filter((l) => l.includes("="))
    .map((l) => [l.slice(0, l.indexOf("=")).trim(), l.slice(l.indexOf("=") + 1).trim()])
);

const API = process.env.API_URL ?? "http://localhost:8787";

const res = await fetch(`${API}/suggest`, {
  method: "POST",
  headers: { "Content-Type": "application/json", "x-app-secret": vars.APP_SHARED_SECRET },
  body: JSON.stringify({
    goal: "Keep the project scope realistic",
    tone: "polite",
    turns: [
      { speaker: "me", text: "We've finished the login and profile screens." },
      { speaker: "other", text: "Great. I'd also like the payments feature added before Friday's demo." },
    ],
  }),
});

console.log(res.status, JSON.stringify(await res.json(), null, 2));
