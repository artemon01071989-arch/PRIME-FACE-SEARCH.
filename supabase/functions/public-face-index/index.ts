import { createClient } from "npm:@supabase/supabase-js@2.57.4";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const admin = createClient(SUPABASE_URL, SERVICE_KEY, { auth: { persistSession: false, autoRefreshToken: false } });
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS", "Content-Type": "application/json" };

function reply(body: unknown, status = 200) { return new Response(JSON.stringify(body), { status, headers: cors }); }
function isPrivateIp(ip: string): boolean {
  const s = ip.toLowerCase();
  if (s === "::1" || s.startsWith("fc") || s.startsWith("fd") || s.startsWith("fe80:") || s.startsWith("::ffff:127.") || s.startsWith("::ffff:10.") || s.startsWith("::ffff:192.168.")) return true;
  const p = s.split(".").map(Number);
  if (p.length !== 4 || p.some(n => !Number.isInteger(n) || n < 0 || n > 255)) return true;
  return p[0] === 0 || p[0] === 10 || p[0] === 127 || (p[0] === 169 && p[1] === 254) || (p[0] === 172 && p[1] >= 16 && p[1] <= 31) || (p[0] === 192 && p[1] === 168) || p[0] >= 224;
}
async function validatePublicUrl(raw: string): Promise<URL> {
  if (typeof raw !== "string" || raw.length > 2048) throw new Error("URL is invalid or too long");
  const u = new URL(raw);
  if (u.protocol !== "https:" || u.username || u.password || !u.hostname || u.port && u.port !== "443") throw new Error("Only public HTTPS URLs are allowed");
  const host = u.hostname.toLowerCase();
  if (host === "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) throw new Error("Local hosts are blocked");
  if (/^\d{1,3}(\.\d{1,3}){3}$/.test(host) && isPrivateIp(host)) throw new Error("Private IP addresses are blocked");
  if (host.includes(":")) throw new Error("IP literal hosts are blocked");
  let resolved = false;
  for (const kind of ["A", "AAAA"] as const) {
    try {
      const records = await Deno.resolveDns(host, kind);
      if (records.length) resolved = true;
      if (records.some(isPrivateIp)) throw new Error("Host resolves to a private address");
    } catch (e) {
      if (String(e).includes("private address")) throw e;
    }
  }
  if (!resolved) throw new Error("Host could not be safely resolved");
  return u;
}
async function safeFetch(raw: string, accept: string, maxBytes: number): Promise<{ response: Response; url: URL; bytes: Uint8Array }> {
  let current = await validatePublicUrl(raw);
  for (let i = 0; i < 4; i++) {
    const res = await fetch(current, { redirect: "manual", headers: { "User-Agent": "PRIME-FACE-INDEX/0.1 (+public-web-index; respects robots.txt)", "Accept": accept } });
    if ([301,302,303,307,308].includes(res.status)) {
      const loc = res.headers.get("location");
      if (!loc) throw new Error("Redirect without location");
      current = await validatePublicUrl(new URL(loc, current).toString());
      continue;
    }
    if (!res.ok) throw new Error("Source returned HTTP " + res.status);
    const len = Number(res.headers.get("content-length") || 0);
    if (len > maxBytes) throw new Error("Response exceeds size limit");
    const reader = res.body?.getReader();
    if (!reader) throw new Error("Empty response");
    const chunks: Uint8Array[] = []; let total = 0;
    while (true) {
      const { done, value } = await reader.read(); if (done) break;
      total += value.length; if (total > maxBytes) { await reader.cancel(); throw new Error("Response exceeds size limit"); }
      chunks.push(value);
    }
    const bytes = new Uint8Array(total); let offset = 0;
    for (const c of chunks) { bytes.set(c, offset); offset += c.length; }
    return { response: res, url: current, bytes };
  }
  throw new Error("Too many redirects");
}
function decodeEntities(s: string) { return s.replace(/&amp;/gi, "&").replace(/&quot;/gi, '"').replace(/&#39;|&apos;/gi, "'").replace(/&lt;/gi, "<").replace(/&gt;/gi, ">"); }
function extractImages(html: string, base: URL): string[] {
  const found = new Set<string>();
  const add = (v: string) => { try { const u = new URL(decodeEntities(v.trim()), base); if (u.protocol === "https:" && !u.username && !u.password) found.add(u.toString()); } catch {} };
  const tags = html.match(/<meta\b[^>]*>|<img\b[^>]*>/gi) || [];
  for (const tag of tags) {
    const prop = tag.match(/(?:property|name)\s*=\s*["'](?:og:image|twitter:image)["'][^>]*content\s*=\s*["']([^"']+)/i) || tag.match(/content\s*=\s*["']([^"']+)["'][^>]*(?:property|name)\s*=\s*["'](?:og:image|twitter:image)["']/i);
    if (prop) add(prop[1]);
    if (/^<img/i.test(tag)) {
      for (const attr of ["src","data-src","data-original"]) { const m = tag.match(new RegExp("\\b" + attr + "\\s*=\\s*[\"']([^\"']+)", "i")); if (m) add(m[1]); }
      const ss = tag.match(/\bsrcset\s*=\s*["']([^"']+)/i);
      if (ss) for (const item of ss[1].split(",")) add(item.trim().split(/\s+/)[0]);
    }
  }
  return [...found].slice(0, 80);
}
async function robotsAllowed(page: URL): Promise<boolean> {
  const robots = new URL("/robots.txt", page.origin);
  try {
    const { bytes } = await safeFetch(robots.toString(), "text/plain", 128_000);
    const txt = new TextDecoder().decode(bytes);
    let applies = false; let disallow: string[] = [];
    for (const raw of txt.split(/\r?\n/)) {
      const line = raw.split("#")[0].trim(); const m = line.match(/^([^:]+):\s*(.*)$/); if (!m) continue;
      const key = m[1].toLowerCase(), val = m[2].trim();
      if (key === "user-agent") applies = val === "*" || val.toLowerCase().includes("prime-face-index");
      else if (applies && key === "disallow" && val) disallow.push(val);
    }
    return !disallow.some(path => page.pathname.startsWith(path));
  } catch (e) {
    const message = String(e);
    if (message.includes("HTTP 404") || message.includes("HTTP 410")) return true;
    return false;
  }
}
async function quota(userId: string, action: string, limit: number) {
  const { data, error } = await admin.rpc("consume_face_index_quota", { p_user_id: userId, p_action: action, p_limit: limit });
  if (error) throw error;
  if (data !== true) throw new Error("Per-minute quota reached for " + action);
}
Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return reply({ error: "POST required" }, 405);
  try {
    const authHeader = req.headers.get("Authorization") || "";
    const token = authHeader.replace(/^Bearer\s+/i, "");
    if (!token || token === authHeader || !ANON_KEY) return reply({ error: "A valid Supabase user session is required" }, 401);
    const authClient = createClient(SUPABASE_URL, ANON_KEY, { auth: { persistSession: false, autoRefreshToken: false } });
    const { data: auth, error: authError } = await authClient.auth.getUser(token);
    if (authError || !auth.user) return reply({ error: "Unauthorized" }, 401);
    const userId = auth.user.id;
    const body = await req.json();
    const action = body?.action;
    if (action === "crawl_page") {
      await quota(userId, "crawl_page", 20);
      const page = await validatePublicUrl(body.url);
      if (!(await robotsAllowed(page))) return reply({ error: "Robots.txt disallows crawling or cannot be verified; page skipped." }, 403);
      const { response, url, bytes } = await safeFetch(page.toString(), "text/html,application/xhtml+xml", 1_000_000);
      const type = response.headers.get("content-type") || "";
      if (!/text\/html|application\/xhtml\+xml/i.test(type)) return reply({ error: "URL did not return an HTML page" }, 415);
      const html = new TextDecoder().decode(bytes);
      const { data: sourceId, error: enqueueError } = await admin.rpc("upsert_public_face_source", { p_url: url.toString() });
      if (enqueueError) throw enqueueError;
      const urls = extractImages(html, url);
      let added = 0, skipped = 0;
      for (const imageUrl of urls) {
        try {
          const safe = await validatePublicUrl(imageUrl);
          const { error } = await admin.rpc("upsert_public_face_image", { p_source_id: sourceId, p_image_url: safe.toString(), p_image_sha256: null, p_content_type: null, p_width: null, p_height: null });
          if (error) throw error; added++;
        } catch { skipped++; }
      }
      return reply({ ok: true, source_id: sourceId, page_url: url.toString(), discovered_images: urls.length, queued_images: added, skipped_images: skipped, note: "Images are candidates only; a biometric match is not claimed until RetinaFace and ArcFace embeddings are generated." });
    }
    if (action === "pending_images") {
      await quota(userId, "pending_images", 100);
      const { data, error } = await admin.rpc("list_public_face_images", { p_limit: Math.max(1, Math.min(Number(body.limit) || 25, 100)) });
      if (error) throw error;
      return reply({ images: data || [] });
    }
    if (action === "store_embedding" || action === "search") {
      return reply({ error: "Biometric embeddings are intentionally processed only on the user's device and are not stored in the public index." }, 403);
    }
    if (action === "stats") {
      const { data, error } = await admin.rpc("get_public_face_index_stats");
      if (error) throw error;
      return reply({ stats: data?.[0] || data || null });
    }
    return reply({ error: "Unknown action" }, 400);
  } catch (e) {
    return reply({ error: e instanceof Error ? e.message : "Request failed" }, 400);
  }
});