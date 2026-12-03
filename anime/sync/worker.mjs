const PAGE_SIZE = 80;
const UPDATE_LIMIT = 40;
const MAX_BODY = 4_000_000;
const WRITE = `
  INSERT INTO library_records (key, body, changed_at, writer, revision)
  VALUES (?, ?, ?, ?, (SELECT COALESCE(MAX(revision), 0) + 1 FROM library_records))
  ON CONFLICT(key) DO UPDATE SET
    body = excluded.body, changed_at = excluded.changed_at, writer = excluded.writer, revision = excluded.revision
  WHERE excluded.changed_at > library_records.changed_at
     OR (excluded.changed_at = library_records.changed_at AND excluded.writer > library_records.writer)
`;
const READ = `
  SELECT key, body, changed_at AS changedAt, writer, revision
  FROM library_records WHERE revision > ? ORDER BY revision LIMIT ?
`;

function json(body, status = 200) {
  return Response.json(body, { status, headers: { "Cache-Control": "no-store" } });
}

async function isAuthorized(request, env) {
  const token = /^Bearer ([A-Za-z0-9_-]{32,128})$/.exec(request.headers.get("Authorization") ?? "")?.[1];
  if (!token) return false;
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token)));
  const hashes = [env.TV_TOKEN_SHA256, env.TABLET_TOKEN_SHA256];
  let authorized = false;
  for (const hash of hashes) {
    if (!/^[0-9a-f]{64}$/.test(hash ?? "")) continue;
    let difference = 0;
    for (let index = 0; index < digest.length; index++) {
      difference |= digest[index] ^ Number.parseInt(hash.slice(index * 2, index * 2 + 2), 16);
    }
    authorized = (difference === 0) || authorized;
  }
  return authorized;
}

function validUpdate(value, now) {
  return value && /^(?:t:[a-f0-9]{64}|e:[a-f0-9]{64}:[1-9][0-9]{0,4}|p:playback)$/.test(value.key ?? "") &&
    typeof value.body === "string" && value.body.length > 0 && value.body.length <= (value.key === "p:playback" ? 300_000 : 2800) &&
    /^[a-f0-9-]{36}$/.test(value.writer ?? "") &&
    Number.isSafeInteger(value.changedAt) && value.changedAt > 0 && value.changedAt <= now + 600_000;
}

async function readBody(request) {
  const reader = request.body?.getReader();
  if (!reader) return null;
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let received = 0;
  let text = "";
  while (true) {
    const { done, value } = await reader.read();
    if (done) return JSON.parse(text + decoder.decode());
    received += value.byteLength;
    if (received > MAX_BODY) {
      await reader.cancel();
      return null;
    }
    text += decoder.decode(value, { stream: true });
  }
}

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (path === "/health" && request.method === "GET") return json({ ok: true });
    if (path !== "/v1/sync" || request.method !== "POST") return json({ error: "not_found" }, 404);
    if (!(await isAuthorized(request, env))) return json({ error: "unauthorized" }, 401);

    let body;
    try {
      body = await readBody(request);
    } catch {
      return json({ error: "invalid_json" }, 400);
    }
    const now = Date.now();
    if (!body || !Number.isSafeInteger(body.cursor) || body.cursor < 0 || !Array.isArray(body.updates) ||
        body.updates.length > UPDATE_LIMIT || !body.updates.every(row => validUpdate(row, now))) {
      return json({ error: "invalid_sync" }, 400);
    }
    const statements = body.updates.map(row => env.DB.prepare(WRITE).bind(row.key, row.body, row.changedAt, row.writer));
    statements.push(env.DB.prepare(READ).bind(body.cursor, PAGE_SIZE + 1));
    const result = await env.DB.batch(statements);
    const rows = result.at(-1).results;
    const page = rows.slice(0, PAGE_SIZE);
    return json({
      cursor: page.at(-1)?.revision ?? body.cursor,
      more: rows.length > PAGE_SIZE,
      updates: page.map(({ revision, ...row }) => row),
    });
  },
};
