// POST /gemini/models/<model>:generateContent — forwards to Google's Gemini API with a key kept on the server.
// Keys (GEMINI_KEY_1 .. GEMINI_KEY_10) are tried one after another: when one is out of quota or refused, the next is used.
import { checkAppKey, readGeminiKeys, shuffle } from "../_shared.js";

const ALLOWED_MODELS = new Set(["gemini-3.5-flash", "gemini-2.5-flash"]);
const MAX_BODY_CHARS = 40_000_000; // audio travels as base64 text

function googleError(status, message) {
  return new Response(JSON.stringify({ error: { code: status, message } }), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

export async function onRequestPost({ request, env, params }) {
  const bad = checkAppKey(request, env);
  if (bad) return bad;

  const path = Array.isArray(params.path) ? params.path.join("/") : String(params.path || "");
  const m = /^models\/([A-Za-z0-9.\-]+):generateContent$/.exec(path);
  if (!m || !ALLOWED_MODELS.has(m[1])) return googleError(400, "Model or path not allowed on this server");

  const keys = readGeminiKeys(env);
  if (keys.length === 0) return googleError(503, "No Gemini keys are configured on the server");

  const payload = await request.text();
  if (payload.length > MAX_BODY_CHARS) return googleError(413, "Request too large");

  let sawQuota = false;
  let last = null;
  for (const key of shuffle(keys)) {
    let res;
    try {
      res = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${m[1]}:generateContent`, {
        method: "POST",
        headers: { "x-goog-api-key": key, "Content-Type": "application/json" },
        body: payload,
      });
    } catch (e) {
      last = { status: 502, text: JSON.stringify({ error: { code: 502, message: "Could not reach Gemini" } }) };
      continue;
    }
    const text = await res.text();
    if (res.status === 429) {
      sawQuota = true;
      continue;
    }
    // A key that is refused or invalid: try the next one.
    if (res.status === 403 || (res.status === 400 && /API key not valid|API_KEY_INVALID/i.test(text))) {
      last = { status: res.status, text };
      continue;
    }
    return new Response(text, { status: res.status, headers: { "Content-Type": "application/json" } });
  }
  if (sawQuota) return googleError(429, "All Gemini keys hit their quota or rate limit");
  return new Response(last.text, { status: last.status, headers: { "Content-Type": "application/json" } });
}
