// Cloudflare Worker for FluentFlow — Whisper transcription proxy with per-IP rate limiting.
// Deploy: wrangler deploy (bind Workers AI as `AI` in wrangler.toml).

const RATE_LIMIT_WINDOW_MS = 60_000;
const RATE_LIMIT_MAX = 15; // requests per IP per minute
const buckets = new Map();

function checkRateLimit(ip) {
  const now = Date.now();
  const entry = buckets.get(ip) || { count: 0, resetAt: now + RATE_LIMIT_WINDOW_MS };
  if (now > entry.resetAt) {
    entry.count = 0;
    entry.resetAt = now + RATE_LIMIT_WINDOW_MS;
  }
  entry.count += 1;
  buckets.set(ip, entry);
  return entry.count <= RATE_LIMIT_MAX;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/health") {
      return Response.json({ ok: true, engine: "cloudflare-workers-ai" });
    }
    if (request.method !== "POST" || url.pathname !== "/transcribe") {
      return new Response("Not found", { status: 404 });
    }

    const ip = request.headers.get("CF-Connecting-IP") || "unknown";
    if (!checkRateLimit(ip)) {
      return Response.json({ error: "Rate limit exceeded. Try again shortly." }, { status: 429 });
    }

    try {
      const audioBytes = new Uint8Array(await request.arrayBuffer());
      if (audioBytes.byteLength < 1600 || audioBytes.byteLength > 8 * 1024 * 1024) {
        return Response.json({ error: "Invalid audio payload size" }, { status: 400 });
      }

      // Zero-retention: processed directly in memory, nothing stored.
      const result = await env.AI.run("@cf/openai/whisper", {
        audio: [...audioBytes],
      });

      return Response.json({
        text: (result && result.text ? String(result.text) : "").trim(),
        engine: "cloudflare-whisper",
      });
    } catch (err) {
      return Response.json({ error: "Transcription failed" }, { status: 500 });
    }
  },
};
