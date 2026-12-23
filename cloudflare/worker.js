// Cloudflare Worker for FluentFlow — Protected, zero-retention Whisper via Workers AI.
// Uses whisper-large-v3-turbo for far better accuracy (e.g. "YouTube" vs "You too"),
// with automatic fallback to @cf/openai/whisper if needed.
// Set secret before use: wrangler secret put APP_API_KEY

function timingSafeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const enc = new TextEncoder();
  const ba = enc.encode(a);
  const bb = enc.encode(b);
  if (ba.byteLength !== bb.byteLength) return false;
  let diff = 0;
  for (let i = 0; i < ba.byteLength; i++) diff |= ba[i] ^ bb[i];
  return diff === 0;
}

function bytesToBase64(bytes) {
  let binary = "";
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(binary);
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/health") {
      return Response.json({
        ok: true,
        engine: "cloudflare-whisper-large-v3-turbo",
        auth: Boolean(env.APP_API_KEY),
      });
    }
    if (request.method !== "POST" || url.pathname !== "/transcribe") {
      return new Response("Not found", { status: 404 });
    }

    const expected = env.APP_API_KEY || "";
    const provided = request.headers.get("X-App-Key") || "";
    if (!expected || !timingSafeEqual(provided, expected)) {
      return Response.json({ error: "Unauthorized" }, { status: 401 });
    }

    try {
      const audioBytes = new Uint8Array(await request.arrayBuffer());
      if (audioBytes.byteLength < 1600 || audioBytes.byteLength > 8 * 1024 * 1024) {
        return Response.json({ error: "Invalid audio payload size" }, { status: 400 });
      }

      const lang = (request.headers.get("X-Language") || "en").slice(0, 2).toLowerCase();
      let text = "";
      let engine = "cloudflare-whisper-large-v3-turbo";

      try {
        const b64 = bytesToBase64(audioBytes);
        const turboRes = await env.AI.run("@cf/openai/whisper-large-v3-turbo", {
          audio: b64,
          task: "transcribe",
          language: lang || "en",
          vad_filter: true,
        });
        text = (turboRes && turboRes.text ? String(turboRes.text) : "").trim();
      } catch (_turboErr) {
        engine = "cloudflare-whisper";
        const fallbackRes = await env.AI.run("@cf/openai/whisper", {
          audio: [...audioBytes],
        });
        text = (fallbackRes && fallbackRes.text ? String(fallbackRes.text) : "").trim();
      }

      return Response.json({ text, engine, retention: "zero" });
    } catch (_err) {
      return Response.json({ error: "Transcription failed" }, { status: 500 });
    }
  },
};
