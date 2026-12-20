// Cloudflare Worker for FluentFlow — Zero-retention Whisper transcription via Workers AI.
// Deploy: wrangler deploy (binds Workers AI as `AI` in wrangler.toml).

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/health") {
      return Response.json({ ok: true, engine: "cloudflare-workers-ai", retention: "zero" });
    }
    if (request.method !== "POST" || url.pathname !== "/transcribe") {
      return new Response("Not found", { status: 404 });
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
