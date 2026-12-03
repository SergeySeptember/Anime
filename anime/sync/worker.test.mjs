import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { test } from "node:test";
import assert from "node:assert/strict";
import worker from "./worker.mjs";

const tvToken = "local-tv-test-token".padEnd(40, "0");
const padToken = "local-pad-test-token".padEnd(40, "0");
const hash = (token) => createHash("sha256").update(token).digest("hex");

function setup() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("./schema.sql", import.meta.url), "utf8"));
  const env = {
    TV_TOKEN_SHA256: hash(tvToken),
    TABLET_TOKEN_SHA256: hash(padToken),
    DB: {
      prepare: (sql) => ({
        bind: (...args) => () => ({ results: db.prepare(sql).all(...args) }),
      }),
      batch: async (statements) => {
        db.exec("BEGIN");
        try {
          const results = statements.map((run) => run());
          db.exec("COMMIT");
          return results;
        } catch (error) {
          db.exec("ROLLBACK");
          throw error;
        }
      },
    },
  };
  const sync = (token, cursor, updates = []) => worker.fetch(new Request("https://local.test/v1/sync", {
    method: "POST",
    headers: token ? { Authorization: `Bearer ${token}` } : {},
    body: JSON.stringify({ cursor, updates }),
  }), env);
  return { db, sync };
}

test("TV receives the position from the tablet and a late retry cannot roll it back", async () => {
  const { db, sync } = setup();
  try {
    const changedAt = Date.now();
    const row = { key: `e:${"a".repeat(64)}:3`, body: '{"position":754000}', changedAt, writer: "b".repeat(36) };
    assert.equal((await sync(null, 0, [row])).status, 401);
    const first = await (await sync(padToken, 0, [row])).json();
    assert.deepEqual(first.updates, [row]);
    const tv = await (await sync(tvToken, 0)).json();
    assert.equal(JSON.parse(tv.updates[0].body).position, 754000);
    const rewind = { ...row, body: '{"position":700000}', changedAt: changedAt + 1, writer: "c".repeat(36) };
    await sync(tvToken, tv.cursor, [rewind]);
    const pad = await (await sync(padToken, first.cursor, [row])).json();
    assert.deepEqual(pad.updates, [rewind]);
    const retry = await (await sync(padToken, pad.cursor, [rewind])).json();
    assert.deepEqual(retry.updates, []);
    assert.equal(retry.cursor, pad.cursor);
    assert.equal((await sync(tvToken, 0, [{ ...row, key: "bad-key" }])).status, 400);
  } finally {
    db.close();
  }
});

test("a new device receives every page exactly once", async () => {
  const { db, sync } = setup();
  try {
    const rows = Array.from({ length: 401 }, (_, index) => ({
      key: `e:${"a".repeat(64)}:${index + 1}`, body: "{}", changedAt: 123, writer: "b".repeat(36),
    }));
    for (let start = 0; start < rows.length; start += 40) {
      assert.equal((await sync(padToken, 0, rows.slice(start, start + 40))).status, 200);
    }
    const page = await (await sync(tvToken, 0)).json();
    assert.equal(page.more, true);
    assert.deepEqual(page.updates, rows.slice(0, 80));
    let cursor = page.cursor;
    const received = [...page.updates];
    let next;
    do {
      next = await (await sync(tvToken, cursor)).json();
      received.push(...next.updates);
      assert.ok(next.cursor > cursor);
      cursor = next.cursor;
    } while (next.more);
    assert.deepEqual(received, rows);
  } finally {
    db.close();
  }
});

test("offline edits on different titles survive and a deliberate rewind is synchronized", async () => {
  const { db, sync } = setup();
  try {
    const base = { changedAt: Date.now() - 1000, writer: "b".repeat(36) };
    const a = { ...base, key: `e:${"a".repeat(64)}:1`, body: '{"position":900000}' };
    const b = { ...base, key: `e:${"b".repeat(64)}:2`, body: '{"position":400000}', writer: "c".repeat(36) };
    const first = await (await sync(tvToken, 0, [a])).json();
    await sync(padToken, 0, [b]);
    const rewind = { ...a, changedAt: base.changedAt + 1, body: '{"position":100000}' };
    const updated = await (await sync(tvToken, first.cursor, [rewind])).json();
    assert.deepEqual(new Set(updated.updates.map(row => row.key)), new Set([a.key, b.key]));
    await sync(padToken, 0, [a]);
    const all = await (await sync(tvToken, 0)).json();
    assert.equal(JSON.parse(all.updates.find(row => row.key === a.key).body).position, 100000);
  } finally { db.close(); }
});

test("equal-time conflicts converge independent of arrival order", async () => {
  for (const reverse of [false, true]) {
    const { db, sync } = setup();
    try {
      const a = { key: `t:${"a".repeat(64)}`, body: '{"status":"Planned"}', changedAt: 123, writer: "b".repeat(36) };
      const b = { ...a, body: '{"status":"Watching"}', writer: "c".repeat(36) };
      for (const row of reverse ? [b, a] : [a, b]) await sync(tvToken, 0, [row]);
      assert.deepEqual((await (await sync(padToken, 0)).json()).updates, [b]);
    } finally { db.close(); }
  }
});

test("shared preferences use a separate record and reject unauthorized writes", async () => {
  const { db, sync } = setup();
  try {
    const row = { key: "p:playback", body: JSON.stringify({ players: ["AnimeLIB"], voices: ["AniLibria.TV"] }), changedAt: 123, writer: "b".repeat(36) };
    assert.equal((await sync("wrong-key".padEnd(40, "0"), 0, [row])).status, 401);
    assert.deepEqual((await (await sync(tvToken, 0)).json()).updates, []);
    await sync(padToken, 0, [row]);
    assert.deepEqual((await (await sync(tvToken, 0)).json()).updates, [row]);
  } finally { db.close(); }
});
