"use strict";

const express = require("express");
const vision = require("@google-cloud/vision");

const app = express();
const client = new vision.ImageAnnotatorClient();
const PORT = Number(process.env.PORT || 8080);
const API_TOKEN = process.env.PRIME_API_TOKEN;

app.disable("x-powered-by");
app.use(express.json({ limit: "6mb" }));

const windows = new Map();
function allowRequest(key) {
  const now = Date.now();
  const entry = windows.get(key) || { start: now, count: 0 };
  if (now - entry.start >= 60_000) {
    entry.start = now;
    entry.count = 0;
  }
  entry.count += 1;
  windows.set(key, entry);
  return entry.count <= 10;
}

app.get("/health", (_req, res) => res.status(200).json({ ok: true, service: "prime-face-search-web-detection" }));

app.post("/v1/web-detection", async (req, res) => {
  if (!API_TOKEN || !req.get("authorization") ||
      req.get("authorization") !== `Bearer ${API_TOKEN}`) {
    return res.status(401).json({ error: "unauthorized" });
  }
  const caller = req.ip || "unknown";
  if (!allowRequest(caller)) {
    return res.status(429).json({ error: "rate_limited", retryAfterSeconds: 60 });
  }

  const encoded = req.body && req.body.imageBase64;
  if (typeof encoded !== "string" || encoded.length < 100 || encoded.length > 5_500_000) {
    return res.status(400).json({ error: "invalid_image_payload" });
  }
  const base64 = encoded.replace(/^data:image\/[a-zA-Z0-9.+-]+;base64,/, "");
  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(base64) || base64.length % 4 !== 0) {
    return res.status(400).json({ error: "invalid_base64" });
  }

  try {
    const bytes = Buffer.from(base64, "base64");
    if (bytes.length > 4 * 1024 * 1024) {
      return res.status(413).json({ error: "image_too_large" });
    }
    const [result] = await client.webDetection({
      image: { content: bytes },
      imageContext: { webDetectionParams: { includeGeoResults: false } }
    });
    const web = result.webDetection || {};
    const images = [
      ...(web.fullMatchingImages || []).map(x => ({ url: x.url, match: "full" })),
      ...(web.partialMatchingImages || []).map(x => ({ url: x.url, match: "partial" })),
      ...(web.visuallySimilarImages || []).map(x => ({ url: x.url, match: "visual" }))
    ].filter(x => typeof x.url === "string" && x.url.startsWith("https://"));
    const pages = (web.pagesWithMatchingImages || [])
      .filter(x => typeof x.url === "string" && x.url.startsWith("https://"))
      .map(x => ({ url: x.url, title: x.pageTitle || "", fullMatchingImages: (x.fullMatchingImages || []).map(i => i.url).filter(Boolean) }));
    const entities = (web.webEntities || []).map(x => ({ description: x.description || "", score: x.score || 0 })).filter(x => x.description);
    res.set("Cache-Control", "no-store");
    return res.json({ images: images.slice(0, 60), pages: pages.slice(0, 40), entities: entities.slice(0, 20) });
  } catch (error) {
    const code = error && (error.code || error.status);
    const status = code === 8 || code === 429 ? 429 : 502;
    console.error("Vision Web Detection failed:", code || "unknown");
    return res.status(status).json({ error: status === 429 ? "vision_quota_or_rate_limit" : "vision_request_failed" });
  }
});

app.listen(PORT, "0.0.0.0", () => {
  console.log(`PRIME Web Detection service listening on ${PORT}`);
});
