import { SYSTEM_PROMPT, buildUserMessage } from "./prompt";
import type { SuggestRequest, Suggestions, TokenResponse } from "../../shared/types";
import type { DailyCap } from "./dailyCap";

export { DailyCap } from "./dailyCap";

export interface Env {
  DEEPGRAM_API_KEY: string;
  ANTHROPIC_API_KEY: string;
  /** Simple shared secret for the prototype. Replace with real auth before a public launch. */
  APP_SHARED_SECRET: string;
  ANTHROPIC_MODEL?: string;
  DAILY_CAP: DurableObjectNamespace<DailyCap>;
  /** Max /suggest calls per UTC day, across all users. */
  SUGGEST_DAILY_LIMIT?: string;
  /** Max /token calls (Deepgram sessions and reconnects) per UTC day, across all users. */
  TOKEN_DAILY_LIMIT?: string;
}

/** Counts one use of `key` against today's limit; false once the limit is reached. */
async function withinDailyCap(env: Env, key: string, limit: string | undefined, fallback: number): Promise<boolean> {
  const max = Number(limit) > 0 ? Number(limit) : fallback;
  const cap = env.DAILY_CAP.get(env.DAILY_CAP.idFromName("global"));
  return cap.take(key, max);
}

const CORS: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "POST, GET, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, x-app-secret",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", ...CORS },
  });
}

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);

    if (req.method === "OPTIONS") return new Response(null, { headers: CORS });
    if (url.pathname === "/health") return json({ ok: true });

    if (req.headers.get("x-app-secret") !== env.APP_SHARED_SECRET) {
      return json({ error: "unauthorized" }, 401);
    }

    try {
      if (req.method === "POST" && url.pathname === "/token") {
        if (!(await withinDailyCap(env, "token", env.TOKEN_DAILY_LIMIT, 50))) return json({ error: "daily limit reached" }, 429);
        return await getDeepgramToken(env);
      }
      if (req.method === "POST" && url.pathname === "/suggest") {
        if (!(await withinDailyCap(env, "suggest", env.SUGGEST_DAILY_LIMIT, 500))) return json({ error: "daily limit reached" }, 429);
        return await suggest(req, env);
      }
      return json({ error: "not found" }, 404);
    } catch (err) {
      console.error(err);
      return json({ error: "internal error" }, 500);
    }
  },
};

/** Returns a short-lived Deepgram JWT so the app never sees the real API key. */
async function getDeepgramToken(env: Env): Promise<Response> {
  const res = await fetch("https://api.deepgram.com/v1/auth/grant", {
    method: "POST",
    headers: {
      Authorization: `Token ${env.DEEPGRAM_API_KEY}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ ttl_seconds: 60 }),
  });
  if (!res.ok) {
    console.error("Deepgram grant failed", res.status, await res.text());
    return json({ error: "token failed" }, 502);
  }
  const data = (await res.json()) as TokenResponse;
  return json({ access_token: data.access_token, expires_in: data.expires_in });
}

const SUGGEST_TOOL = {
  name: "suggest_replies",
  description: "Return three short spoken replies to the other person's latest turn.",
  input_schema: {
    type: "object",
    properties: {
      agree: { type: "string", description: "Reply that agrees." },
      disagree: { type: "string", description: "Reply that politely disagrees." },
      neutral: { type: "string", description: "Neutral reply or clarifying question." },
    },
    required: ["agree", "disagree", "neutral"],
  },
};

async function suggest(req: Request, env: Env): Promise<Response> {
  let body: SuggestRequest;
  try {
    body = (await req.json()) as SuggestRequest;
  } catch {
    return json({ error: "invalid JSON" }, 400);
  }
  if (!Array.isArray(body.turns) || body.turns.length === 0) {
    return json({ error: "turns is required" }, 400);
  }

  const started = Date.now();
  const res = await fetch("https://api.anthropic.com/v1/messages", {
    method: "POST",
    headers: {
      "x-api-key": env.ANTHROPIC_API_KEY,
      "anthropic-version": "2023-06-01",
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      model: env.ANTHROPIC_MODEL ?? "claude-haiku-5-5",
      max_tokens: 400,
      system: SYSTEM_PROMPT,
      tools: [SUGGEST_TOOL],
      tool_choice: { type: "tool", name: "suggest_replies" },
      messages: [{ role: "user", content: buildUserMessage(body) }],
    }),
  });

  if (!res.ok) {
    console.error("Anthropic error", res.status, await res.text());
    return json({ error: "model failed" }, 502);
  }

  const data = (await res.json()) as {
    content: Array<{ type: string; name?: string; input?: Suggestions }>;
  };
  const tool = data.content.find((c) => c.type === "tool_use" && c.name === "suggest_replies");
  if (!tool?.input) return json({ error: "no suggestions returned" }, 502);

  return json({ ...tool.input, latency_ms: Date.now() - started });
}
