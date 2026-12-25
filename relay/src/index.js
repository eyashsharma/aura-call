import { DurableObject } from "cloudflare:workers";

// A small relay between whoever may ring a phone and the phone itself. It speaks
// the part of the ntfy protocol that Aura Call uses:
//
//   POST /ADDRESS                 keeps a message and hands it to the phone
//   GET  /ADDRESS/ws?since=SINCE  a WebSocket with what came since a message or a time
//
// One Durable Object does it all, and sleeps while the phone is connected. So a
// day of listening takes next to nothing of Cloudflare's free plan, however many
// addresses strangers make up.

const PATH = /^\/(aura-[0-9a-f]{40})(\/ws)?$/;
const LARGEST = 4096;
const MOST_MESSAGES = 500;
const MOST_PHONES = 20;
const KEEP_SECONDS = 24 * 60 * 60;
const FORGET_PHONE_SECONDS = 30 * 24 * 60 * 60;
/** The phone takes a connection for dead after 100 seconds without a sign. */
const SIGN_MILLIS = 45 * 1000;
const CLEAN_MILLIS = 60 * 60 * 1000;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/") return say(200, "The Aura Call relay is running.");
    const path = PATH.exec(url.pathname);
    if (!path) return say(404, "This is not a ring address.");
    if (path[2]) {
      if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") return say(426, "Only a WebSocket can listen here.");
    } else if (request.method !== "POST") {
      return say(405, "Send a message with POST.");
    }
    try {
      return await env.RELAY.get(env.RELAY.idFromName("relay")).fetch(request);
    } catch {
      return say(503, "The relay cannot take this now. Cloudflare may have stopped it for today, because a daily limit is reached.");
    }
  },
};

export class Relay extends DurableObject {
  constructor(state, env) {
    super(state, env);
    this.sql = state.storage.sql;
    this.sql.exec("CREATE TABLE IF NOT EXISTS messages (id INTEGER PRIMARY KEY AUTOINCREMENT, address TEXT, time INTEGER, words TEXT)");
    this.sql.exec("CREATE INDEX IF NOT EXISTS by_time ON messages (time)");
    this.sql.exec("CREATE TABLE IF NOT EXISTS phones (address TEXT PRIMARY KEY, seen INTEGER)");
  }

  async fetch(request) {
    const url = new URL(request.url);
    const [, address, listens] = PATH.exec(url.pathname);
    return listens ? this.listen(address, url.searchParams.get("since") ?? "") : this.take(address, request);
  }

  async listen(address, since) {
    this.clean();
    // A phone that is known always gets in. Strangers can only use up the room for new ones.
    if (!this.knows(address) && this.count("SELECT COUNT(*) AS n FROM phones") >= MOST_PHONES) {
      return say(403, "This relay has no room for another phone.");
    }
    this.sql.exec("INSERT OR REPLACE INTO phones VALUES (?, ?)", address, now());
    // A phone listens once. What is left of an earlier connection only gets in the way.
    for (const old of this.ctx.getWebSockets(address)) close(old);
    const [theirs, ours] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(ours, [address]);
    ours.send(JSON.stringify({ event: "open", time: now() }));
    for (const row of this.missed(address, since)) ours.send(line(row));
    await this.wakeWithin(SIGN_MILLIS);
    return new Response(null, { status: 101, webSocket: theirs });
  }

  async take(address, request) {
    const bytes = await request.arrayBuffer();
    if (bytes.byteLength > LARGEST) return say(413, "The message is too long.");
    this.clean();
    if (!this.knows(address)) return say(404, "No phone listens at this address.");
    if (this.count("SELECT COUNT(*) AS n FROM messages WHERE address = ?", address) >= MOST_MESSAGES) {
      return say(429, "Too many messages for this phone in one day.");
    }
    const row = this.sql.exec("INSERT INTO messages (address, time, words) VALUES (?, ?, ?) RETURNING id, time, words",
      address, now(), new TextDecoder().decode(bytes)).one();
    for (const phone of this.ctx.getWebSockets(address)) send(phone, line(row));
    await this.wakeWithin(CLEAN_MILLIS);
    return new Response(line(row) + "\n", { headers: { "Content-Type": "application/json" } });
  }

  /** Shows the phones that the connection is alive, and deletes what is old. */
  async alarm() {
    const phones = this.ctx.getWebSockets();
    for (const phone of phones) {
      send(phone, JSON.stringify({ event: "keepalive", time: now() }));
      for (const address of this.ctx.getTags(phone)) {
        this.sql.exec("UPDATE phones SET seen = ? WHERE address = ? AND seen < ?", now(), address, now() - 24 * 60 * 60);
      }
    }
    this.clean();
    if (phones.length) await this.wakeWithin(SIGN_MILLIS);
    else if (this.count("SELECT COUNT(*) AS n FROM messages")) await this.wakeWithin(CLEAN_MILLIS);
  }

  webSocketMessage() {
    // The phone only listens.
  }

  webSocketClose(phone) {
    close(phone);
  }

  webSocketError(phone) {
    close(phone);
  }

  /** What came after a message, or since a time. Ids begin with a letter, so the two cannot be mixed up. */
  missed(address, since) {
    if (/^[0-9]{1,12}$/.test(since)) {
      return this.sql.exec("SELECT id, time, words FROM messages WHERE address = ? AND time >= ? ORDER BY id", address, Number(since)).toArray();
    }
    const last = /^m([0-9]{1,15})$/.exec(since);
    const newest = this.sql.exec("SELECT seq FROM sqlite_sequence WHERE name = 'messages'").toArray()[0]?.seq ?? 0;
    // An id that this relay has not given yet is from before it was set up anew.
    const after = last && Number(last[1]) <= newest ? Number(last[1]) : 0;
    return this.sql.exec("SELECT id, time, words FROM messages WHERE address = ? AND id > ? ORDER BY id", address, after).toArray();
  }

  knows(address) {
    return this.count("SELECT COUNT(*) AS n FROM phones WHERE address = ?", address) > 0;
  }

  count(query, ...values) {
    return this.sql.exec(query, ...values).one().n;
  }

  clean() {
    this.sql.exec("DELETE FROM messages WHERE time < ?", now() - KEEP_SECONDS);
    this.sql.exec("DELETE FROM phones WHERE seen < ?", now() - FORGET_PHONE_SECONDS);
  }

  async wakeWithin(millis) {
    const next = await this.ctx.storage.getAlarm();
    if (next === null || next > Date.now() + millis || next < Date.now() - SIGN_MILLIS) await this.ctx.storage.setAlarm(Date.now() + millis);
  }
}

function now() {
  return Math.floor(Date.now() / 1000);
}

function line(row) {
  return JSON.stringify({ id: "m" + row.id, time: row.time, event: "message", message: row.words });
}

function say(status, words) {
  return new Response(words + "\n", { status, headers: { "Content-Type": "text/plain; charset=utf-8" } });
}

function send(phone, words) {
  try {
    phone.send(words);
  } catch {
    // It is gone. The phone gets what it missed when it comes back.
  }
}

function close(phone) {
  try {
    phone.close(1000, "");
  } catch {
    // It was closed already.
  }
}
