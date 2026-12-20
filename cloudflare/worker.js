// Cloudflare Worker for FluentFlow — Protected, zero-retention Whisper via Workers AI.
// Set secret before use: wrangler secret put APP_API_KEY

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/health") {
      return Response.json({ ok: true, engine: "cloudflare-workers-ai", auth: Boolean(env.APP_API_KEY) });
    }
    if (request.method !== "POST" || url.pathname !== "/transcribe") {
      return new Response("Not found", { status: 404 });
    }

    // Require matching X-App-Key secret header.
    const expected = env.APP_API_KEY || "";
    const provided = request.headers.get("X-App-Key") || "";
    if (!expected || provided !== expected) {
      return Response.json({ error: "Unauthorized" }, { status: 401 });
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
        retention: "zero",
      });
    } catch (err) {
      return Response.json({ error: "Transcription failed" }, { status: 500 });
    }
  },
};
