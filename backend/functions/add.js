// GET /add?token=... — adds ANOTHER channel to an existing connection (link comes from the add_channel tool).
import { originOf, randomToken } from "./_oauth.js";
import { put, take } from "./_store.js";
import { googleAuthUrl } from "./_google.js";

export async function onRequestGet({ request, env }) {
  const token = new URL(request.url).searchParams.get("token") || "";
  const rec = await take(env, "addreq:" + token);
  if (!rec) {
    return new Response(
      '<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><body style="font-family:sans-serif;padding:24px"><h3>YTIQ</h3><p>This link expired or was already used. Ask Claude for a new one.</p>',
      { status: 400, headers: { "Content-Type": "text/html; charset=utf-8" } }
    );
  }
  const reqId = randomToken(24);
  await put(env, "authreq:" + reqId, { mode: "add", ownerId: rec.ownerId }, 600);
  return Response.redirect(googleAuthUrl(env, originOf(request), reqId), 302);
}
