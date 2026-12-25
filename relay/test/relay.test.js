// Runs the relay in Cloudflare's own runtime on this computer.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, before, test } from "node:test";

const home = new URL("..", import.meta.url).pathname;
const data = mkdtempSync(join(tmpdir(), "relay-"));
let relay, base, made = 0;

/** Starts the relay as wrangler.jsonc describes it. What it kept is still there. */
async function start() {
  relay = spawn("npx", ["wrangler", "dev", "--port", "0", "--ip", "127.0.0.1", "--persist-to", data, "--show-interactive-dev-session=false"],
    { cwd: home, detached: true, env: { ...process.env, WRANGLER_SEND_METRICS: "false", WRANGLER_HIDE_BANNER: "true" } });
  base = await new Promise((done, failed) => {
    let said = "";
    const hear = (words) => {
      said += words;
      const found = /Ready on (http:\/\/[0-9.:]+)/.exec(said);
      if (found) done(found[1]);
    };
    relay.stdout.on("data", hear);
    relay.stderr.on("data", hear);
    relay.on("exit", () => failed(new Error(said)));
  });
}

async function stop() {
  const gone = new Promise((done) => relay.on("exit", done));
  process.kill(-relay.pid, "SIGTERM");
  await gone;
}

before(start);
after(async () => {
  await stop();
  rmSync(data, { recursive: true });
});

const address = () => "aura-" + String(++made).padStart(40, "0");
const post = (to, body) => fetch(`${base}/${to}`, { method: "POST", body });
const wait = (millis) => new Promise((done) => setTimeout(done, millis));

/** A phone at this address, with all it gets. */
async function phone(at, since) {
  const socket = new WebSocket(`${base.replace("http", "ws")}/${at}/ws?since=${since}`);
  const got = [];
  socket.onmessage = (message) => got.push(JSON.parse(message.data));
  await new Promise((done, failed) => {
    socket.onopen = done;
    socket.onerror = () => failed(new Error("refused"));
  });
  return {
    socket,
    messages: () => got.filter((one) => one.event === "message"),
    signs: () => got.filter((one) => one.event === "keepalive"),
    async until(count) {
      for (let i = 0; i < 100 && this.messages().length < count; i++) await wait(20);
      assert.equal(this.messages().length, count);
      return this.messages();
    },
  };
}

const seconds = () => Math.floor(Date.now() / 1000);

test("a message reaches the phone at once, word for word", async () => {
  const at = address();
  const listener = await phone(at, seconds());
  const words = '{"type":"call","say":"नमस्ते \\"you\\""}';
  const answer = await post(at, words);
  assert.equal(answer.status, 200);
  const [message] = await listener.until(1);
  assert.equal(message.message, words);
  assert.ok(Math.abs(message.time - seconds()) < 3);
  assert.deepEqual(await answer.json(), message);
});

test("only the phone at that address gets it", async () => {
  const one = address(), other = address();
  const first = await phone(one, seconds()), second = await phone(other, seconds());
  await post(one, "for one");
  await first.until(1);
  await wait(200);
  assert.equal(second.messages().length, 0);
});

test("what came while the phone was away comes later, once and in order", async () => {
  const at = address();
  const early = await phone(at, seconds());
  await post(at, "first");
  const [first] = await early.until(1);
  early.socket.close();
  await wait(200);
  assert.equal((await post(at, "second")).status, 200);
  assert.equal((await post(at, "third")).status, 200);
  const late = await phone(at, first.id);
  assert.deepEqual((await late.until(2)).map((one) => one.message), ["second", "third"]);
  const again = await phone(at, late.messages()[1].id);
  await wait(200);
  assert.equal(again.messages().length, 0);
});

test("a new connection takes the place of the old one", async () => {
  const at = address();
  const old = await phone(at, seconds());
  const next = await phone(at, seconds());
  await post(at, "hello");
  await next.until(1);
  await wait(200);
  assert.equal(old.messages().length, 0);
});

test("nothing is lost when the relay starts anew", async () => {
  const at = address();
  const listener = await phone(at, seconds());
  await post(at, "before");
  const [last] = await listener.until(1);
  listener.socket.close();
  await post(at, "kept");
  await stop();
  await start();
  const back = await phone(at, last.id);
  assert.equal((await back.until(1))[0].message, "kept");
});

test("an id from before the relay was set up anew hides nothing", async () => {
  const at = address();
  (await phone(at, seconds())).socket.close();
  await post(at, "new");
  assert.equal((await (await phone(at, "m999999999")).until(1))[0].message, "new");
});

test("refusals", async () => {
  const at = address();
  assert.equal((await fetch(base)).status, 200);
  assert.equal((await post(at, "x")).status, 404, "no phone was ever there");
  await phone(at, seconds());
  assert.equal((await post(at, "x".repeat(4096))).status, 200);
  assert.equal((await post(at, "x".repeat(4097))).status, 413);
  assert.equal((await fetch(`${base}/${at}`)).status, 405, "nobody can read messages with a plain request");
  assert.equal((await fetch(`${base}/${at}/ws`)).status, 426);
  assert.equal((await post("something", "x")).status, 404);
});

test("strangers cannot push out a phone", async () => {
  const mine = address();
  await phone(mine, seconds());
  let refused = 0;
  for (let i = 0; i < 25; i++) await phone(address(), seconds()).catch(() => refused++);
  assert.ok(refused > 0);
  const back = await phone(mine, seconds());
  await post(mine, "still here");
  await back.until(1);
});

test("the phone gets signs of life, also after the relay slept", { skip: !process.env.SLOW }, async () => {
  const at = "aura-" + "1".padStart(40, "0");
  const listener = await phone(at, seconds());
  await wait(95000);
  assert.equal(listener.signs().length, 2);
  await post(at, "awake");
  await listener.until(1);
});
