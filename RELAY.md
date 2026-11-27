# Setting up a relay server

The relay is a small Cloudflare Worker that passes party data between crew members. Each crew runs its own
relay. Its code isn't in this repo. You can either:

- ask the maintainer for the relay files (`worker.js`, `panel.html`, `wrangler.jsonc`) and follow the steps
  below, or
- write your own. [What a relay must do](#what-a-relay-must-do) lists everything the mod expects, with short
  examples.

It runs on Cloudflare's **free plan**. A crew of about 10 players playing ~14 hours a day stays well inside
the free limits.

## What you need

- A free [Cloudflare](https://dash.cloudflare.com/sign-up) account. No credit card is needed for the free plan.
- [Node.js](https://nodejs.org) 20 or newer (the LTS installer is fine). Check with `node -v`.
- Your Minecraft UUID: look up your name on [namemc.com](https://namemc.com) or [mcuuid.net](https://mcuuid.net).
  Write it **lowercase without dashes**, e.g. `0f1e2d3c4b5a69788796a5b4c3d2e1f0`.
- About 15 minutes.

You don't need a server, a domain or port forwarding. Cloudflare hosts the relay.

## 1. Create the Cloudflare side

1. Sign up at [dash.cloudflare.com](https://dash.cloudflare.com/sign-up) and verify your email.
2. Open **Workers & Pages** once. Cloudflare asks you to pick a **workers.dev subdomain**
   (`<something>.workers.dev`). It's part of your relay's address, so pick something that doesn't name your
   crew or you.

## 2. Get the files ready

Make a folder (e.g. `crew-relay`), put the relay files in it, and open a terminal there.
On Windows: in Explorer, open the folder, type `powershell` in the address bar and press Enter.

```sh
npm install wrangler --save-dev
npx wrangler login        # opens the browser: log in to Cloudflare and click Allow
npx wrangler whoami       # should print your account
```

The folder should then look like this:

```
crew-relay/
  worker.js         relay code
  panel.html        admin web page
  wrangler.jsonc    settings (next step)
  package.json      created by npm
  node_modules/     created by npm, never share or upload this
```

On Windows, if PowerShell says running scripts is disabled, use `npx.cmd` instead of `npx`.

## 3. Configure

Open `wrangler.jsonc` in any text editor and change two things:

```jsonc
{
  "name": "my-crew-relay",                          // any name; it becomes part of the address
  "vars": { "ADMIN_UUID": "<your uuid, lowercase, no dashes>" } // who may open the panel from in game
  // leave everything else as it is
}
```

- Pick a `name` that doesn't already exist in your Cloudflare account. Deploying with the name of an
  existing Worker **replaces** it. You can see your Workers under Workers & Pages.
- Leave the `durable_objects` and `migrations` blocks alone. They create the relay's storage on the first
  deploy.

## 4. Set the admin password

This is the password for the web panel. Use a long one that you don't use anywhere else. Type it when asked.
It's stored encrypted at Cloudflare and never appears in any file:

```sh
npx wrangler secret put ADMIN_PASSWORD
```

Check that it's there (this shows only names, never values):

```sh
npx wrangler secret list
```

Wrangler asks for the secret's **value** after the command. Don't type the password as part of the
command, because then it becomes the secret's name.

## 5. Deploy

```sh
npx wrangler deploy
```

It prints the relay's address (`https://<name>.<your-subdomain>.workers.dev`). That address is the only
thing your crew's mods connect to. Keep it inside the crew: the panel's setup lines already contain it, so you
never need to post it anywhere.

Quick check: open `https://<address>/admin` in a browser. You should see the login page.

## 6. Add your crew

1. Open `https://<your relay address>/admin` and log in with the password.
   In game you can also use `/crew panel` (only works for `ADMIN_UUID`).
2. Add each player's Minecraft name, yourself included. The panel shows a **setup line** once:
   `/crew key <key> <address>`.
3. Send each player their own line privately. They paste it in game, then `/crew create` or `/crew join <code>`.

Each key is personal. It locks to the first Minecraft account that uses it, so a leaked key is useless
to anyone else. The panel's **Activity** list flags it if someone tries.

## Managing it later

| In the panel | |
|---|---|
| **New key** | Old key stops working at once and the player is disconnected. Send them the new line |
| **Remove** | Player is disconnected and can't come back |
| **Online now** | Who's in game with the mod, and who runs an outdated version |
| **Activity** | Party joins/leaves/kicks, key changes, panel logins, wrong passwords, misused keys |

- **Change the password:** run `npx wrangler secret put ADMIN_PASSWORD` again.
- **Update the relay** when the maintainer sends new files: replace them (keep your `name` and `ADMIN_UUID`),
  then `npx wrangler deploy`. Players stay whitelisted, because the whitelist is stored at Cloudflare and not in the files.
- **Usage:** Cloudflare dashboard → Workers & Pages → your relay → Metrics.
- **Live logs** (errors, requests) while you test: `npx wrangler tail`.
- **Roll back** a bad update: Workers & Pages → your relay → Deployments → pick the previous version.

## Optional: your own domain

If you already have a domain on Cloudflare, you can give the relay a nicer address: Workers & Pages → your
relay → Settings → **Domains & Routes** → Add → Custom domain (e.g. `relay.example.com`).

Open the panel through the address you want players to use. Setup lines contain whatever address the panel
was opened on. Players who already have a line with the old address keep working, as long as the
`workers.dev` address stays enabled.

## Testing before your crew joins

The mod always connects with `https://` / `wss://`, so it can't talk to `npx wrangler dev` on your PC.
To try changes without touching the live relay:

1. Copy the folder and set a different `name`, e.g. `my-crew-relay-test`.
2. Deploy it, set its own `ADMIN_PASSWORD`, and add yourself in its panel.
3. Paste that test line in game (`/crew key …`), try everything, then paste your normal line again.

For quick checks of the relay alone, `npx wrangler dev` works with a `.dev.vars` file next to
`wrangler.jsonc`:

```
ADMIN_PASSWORD=some-local-password
```

Never upload or share `.dev.vars`.

## Troubleshooting

| What you see | Likely cause | Fix |
|---|---|---|
| `key rejected` in game | wrong or old key, the line was typed with a typo, or the key is bound to another Minecraft account | give them a **New key**; check **Activity** for "used from another account" |
| `That address doesn't look right` | the line was cut off or edited | paste the whole line from the panel again |
| `Key saved, but no relay address yet` | only the key was pasted | paste the full line (key **and** address) |
| `Couldn't join: … ConnectException` / `relay said 5xx` | wrong address, relay not deployed, or a daily free limit was hit | open `https://<address>/admin` in a browser; check Metrics |
| `you were kicked from this party` | the leader kicked them from that party | `/crew create` a new party, or the leader makes a new one |
| `Only the admin can open the panel` | `ADMIN_UUID` doesn't match your account | lowercase, no dashes; redeploy after changing it |
| `Your gang access was changed by the admin` | the admin removed them or issued a new key | send them their new line |
| Panel: `Wrong password` / `too many wrong passwords` | typo, or 5 wrong tries | wait 10 minutes; reset with `wrangler secret put ADMIN_PASSWORD` |
| `wrangler deploy`: `Authentication error` | wrangler isn't logged in, or the login expired | `npx wrangler login` again |
| `wrangler deploy`: migration error | `migrations` or class names were changed | restore them from the original `wrangler.jsonc` |

## Keeping it safe

- Only you should have the panel password and the Cloudflare login. `wrangler login` gives that PC full
  access to your Cloudflare account. Use `npx wrangler logout` on a shared PC.
- `/crew panel` links contain a login token that's valid for 1 hour. Don't share them.
- Don't post the relay address publicly. It's only needed in the setup lines.
- Don't upload the relay folder to a public repo, especially `.dev.vars`.
- If a key leaks, press **New key** for that player. The old one stops working immediately.

## Removing the relay

```sh
npx wrangler delete
```

This removes the Worker, and every mod connected to it stops working. Check
[Cloudflare's Durable Objects docs](https://developers.cloudflare.com/durable-objects/) if you also want
the stored data deleted.

## Good to know

- The relay only accepts whitelisted players with a valid key. Everything else is refused before it reaches
  a party.
- It stores the whitelist, key hashes (not the keys themselves), party marks, rally points and the activity
  log. It doesn't store IP addresses, positions or chat.
- Wrong panel passwords are limited, and the panel locks for a while after several wrong tries.

---

## What a relay must do

This is the contract between the mod and a relay. The examples below are short sketches that show the idea,
not a complete relay. A working relay also needs the whitelist storage, an admin panel and the abuse limits
described here.

Recommended setup on Cloudflare: one **Worker** for routing, one **Durable Object per party** (keyed by the
party code), one singleton Durable Object for the whitelist, keys and invite inboxes. Use **hibernatable
WebSockets** (`ctx.acceptWebSocket`) so idle parties cost nothing.

### Project skeleton

`wrangler.jsonc`:

```jsonc
{
  "name": "my-crew-relay",
  "main": "worker.js",
  "compatibility_date": "2026-11-01",
  "vars": { "ADMIN_UUID": "<your uuid>" },
  "durable_objects": {
    "bindings": [
      { "name": "PARTY", "class_name": "Party" },   // one per party code
      { "name": "ADMIN", "class_name": "Admin" }    // single instance: whitelist, keys, inboxes
    ]
  },
  // SQLite-backed Durable Objects are the ones available on the free plan
  "migrations": [{ "tag": "v1", "new_sqlite_classes": ["Party", "Admin"] }]
}
```

The overall shape of `worker.js` (sketch, not a working relay):

```js
import { DurableObject } from "cloudflare:workers";

export default {
  async fetch(req, env) {
    const admin = env.ADMIN.get(env.ADMIN.idFromName("admin"));
    const who = await keyAuth(req, admin);              // see Authentication
    const m = new URL(req.url).pathname.match(/^\/party\/([0-9a-f]{32})$/);
    if (m && req.headers.get("Upgrade") === "websocket") {
      if (!who) return new Response("bad key", { status: 401 });
      // pass the checked identity on; the Party object trusts only these headers
      const h = new Headers(req.headers);
      h.set("x-uuid", who.uuid); h.set("x-name", who.name);
      return env.PARTY.get(env.PARTY.idFromName(m[1])).fetch(new Request(req, { headers: h }));
    }
    // ... POST /party, /lobby, /invite, /admin, /admin/login, panel API
    return new Response("not found", { status: 404 });
  },
};

export class Party extends DurableObject {
  async fetch(req) {
    const uuid = req.headers.get("x-uuid"), name = req.headers.get("x-name");
    // ... refuse kicked players / full party, pick a leader if there is none
    const [client, server] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(server, [uuid]);           // tag = uuid, so getWebSockets(uuid) finds it
    server.serializeAttachment({ uuid, name });         // survives hibernation
    server.send(JSON.stringify({ t: "hello", you: uuid /* , leader, members, marks, rally, focus */ }));
    this.broadcast({ t: "join", uuid, name }, server);
    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws, raw) {
    // size + rate limit, JSON.parse in try/catch, then one branch per message type
    // that rebuilds the outgoing message from known fields (see the pos sketch below)
  }

  async webSocketClose(ws) {
    // broadcast leave, drop that player's marks, hand leadership on
  }

  broadcast(obj, except) {
    const s = JSON.stringify(obj);
    for (const w of this.ctx.getWebSockets()) if (w !== except) try { w.send(s); } catch {}
  }
}

export class Admin extends DurableObject {
  // whitelist + key hashes in this.ctx.storage, invite inbox sockets, panel tokens, activity log
}
```

Things that commonly go wrong when writing one:

- **The Party object must not trust the mod's own headers.** Only the Worker checks the key, then sets
  `x-uuid`/`x-name` itself. A client could otherwise claim any UUID.
- **State in plain class fields disappears** when an idle object hibernates. Keep anything important in
  `ctx.storage` or in the socket attachment.
- **Party codes must be random**: `crypto.randomUUID()` with the dashes removed gives the 32 hex characters the mod expects. Together with the keys, the code is what
  keeps a party private.

### Authentication

Every request from the mod carries these headers:

| Header | Value |
|---|---|
| `x-gang-key` | the player's personal key, 64 hex characters |
| `x-mc-uuid` | Minecraft UUID, 32 hex, no dashes |
| `x-mc-name` | Minecraft name |
| `x-mod-version` | mod version, e.g. `1.5.1` (WebSockets only) |

The relay stores only a **SHA-256 hash** of each key. On the first use, it binds the key to that UUID.
After that it refuses the key for any other name or UUID.

```js
// sketch: check the key headers against your whitelist storage
async function keyAuth(req, whitelist) {
  const key = req.headers.get("x-gang-key") ?? "";
  const uuid = req.headers.get("x-mc-uuid") ?? "";
  const name = req.headers.get("x-mc-name") ?? "";
  if (!/^[0-9a-f]{64}$/.test(key) || !/^[0-9a-f]{32}$/.test(uuid) || !/^\w{3,16}$/.test(name)) return null;
  const entry = await whitelist.byKeyHash(await sha256(key));     // your storage
  if (!entry || entry.name.toLowerCase() !== name.toLowerCase()) return null;
  if (entry.uuid && entry.uuid !== uuid) return null;            // key already bound to another account
  if (!entry.uuid) await whitelist.bind(entry, uuid);
  return { uuid, name: entry.name };
}
```

Why keys and not a Mojang login check: Mojang's session server refuses requests coming from Cloudflare.

### Endpoints

| Request | Answer |
|---|---|
| `POST /party` | `{"id": "<32 hex>"}`: a new random party code. The code *is* the invite code |
| `GET /party/<id>` (WebSocket) | joins that party. `401` = bad key, `403` = kicked or party full |
| `GET /lobby` (WebSocket) | personal invite inbox, see below |
| `POST /invite` `{"to": name, "party": id}` | `200` = delivered, `404` = that player isn't online with the mod |
| `POST /admin/login` | `{"token": "..."}` for `ADMIN_UUID` only, `403` for everyone else. `/crew panel` opens `<relay>/admin#<token>` |

The address the player pastes (`/crew key <key> <address>`) is used as `https://<address>`, and
`wss://<address>` for WebSockets.

### Lobby (invite inbox)

- The mod sends the text `ping` every 30 s and expects `pong`. On Cloudflare,
  `setWebSocketAutoResponse` answers it without waking the object.
- An invite is pushed as `{"t":"invite","from":"Name","party":"<id>"}`.
- Closing the lobby with code **4010** means access was revoked. The mod leaves its party and deletes its key.
  Do this when the admin removes a player or issues them a new key.

### Party messages: mod → relay

All are JSON text frames with a `t` field. Ignore unknown types; never pass them on.

| `t` | Fields | Who |
|---|---|---|
| `pos` | `x y z hp max abs combat foe dim` | anyone, up to ~3/s plus a 5 s heartbeat |
| `ping` | `kind x y z dim`. `kind` is one of `enemy go retreat defend death help here` | anyone |
| `chat` | `text` | anyone |
| `mark` | `target` (player UUID), `on` (bool) | anyone. Removing someone else's mark: leader only |
| `focus` | `target` (UUID), or no target to clear | leader |
| `rally` | `x y z dim`, or `clear: true` | leader |
| `feed` | `kind` (`kill` or `death`), `other` (enemy name or empty) | anyone |
| `ready_start` | | leader |
| `ready_answer` | `yes` (bool) | anyone, while a check is open |
| `kick` | `target` (UUID) | leader |
| `leader` | `target` (UUID): hand leadership over | leader |

`dim` is an opaque world ID (a hash). The relay just passes it on; the mod uses it to hide markers and
pings from other worlds.

### Party messages: relay → mod

| `t` | Fields | Sent to |
|---|---|---|
| `hello` | `you leader members:[{uuid,name}] marks:{target: markerUuid} rally:{x,y,z,dim}\|null focus:uuid\|null` | the player who just joined |
| `join` / `leave` | `uuid` (+ `name` on join) | everyone else |
| `pos` | `uuid` + the whitelisted fields above | everyone **except** the sender |
| `ping` | `uuid kind x y z dim` | everyone, **including** the sender |
| `chat` / `feed` | `uuid name` + fields | everyone, including the sender |
| `marks` | `marks` (the full map) | everyone, including the sender |
| `focus` | `target` (or `null`) | everyone, including the sender |
| `rally` | `rally` (object or `null`) | everyone, including the sender |
| `ready` | `by answers:{uuid: bool} left` (ms remaining, not a timestamp) | everyone, including the sender |
| `leader` | `uuid` | everyone |

The mod shows your own pings, chat, marks and so on only when the relay sends them back, so echo them to
the sender too.

```js
// sketch: re-build pos from known fields only, so nothing extra (like enemy data) can be smuggled through
const num = (v) => (Number.isFinite(v) ? v : 0);
if (msg.t === "pos") broadcast({
  t: "pos", uuid, x: num(msg.x), y: num(msg.y), z: num(msg.z),
  hp: num(msg.hp), max: Math.min(num(msg.max) || 20, 1024), abs: Math.min(num(msg.abs), 1024),
  combat: msg.combat === true,
  foe: /^\w{0,16}$/.test(msg.foe ?? "") ? msg.foe ?? "" : "",
  dim: String(msg.dim ?? "").slice(0, 64),
}, /* except */ senderSocket);
```

### Close codes the mod understands

| Code | Meaning | Mod does |
|---|---|---|
| `4000` | replaced by a newer connection of the same player | nothing |
| `4003` | kicked | leaves the party and forgets the code |
| `4008` / `4009` | too many messages / message too big or invalid | shows the reason |
| `4010` (lobby) | access revoked | leaves the party and deletes the key |

### Rules a relay should enforce

These keep the mod within server rules (only your own team's data, no radar) and stop abuse:

- **Re-build every message from known fields** (see the `pos` sketch). Never forward raw client JSON.
- **Pings are fixed points**, never something that follows an entity.
- **Leader-only actions:** `focus`, `rally`, `ready_start`, `kick` and `leader` are checked on the relay,
  not just in the mod.
- **Chat:** strip control characters and `§` (Minecraft formatting), and cap the length (e.g. 256).
- **Limits:** cap message size (the mod's messages are well under 512 bytes), messages per second per
  connection (the mod sends at most ~4/s), pings per member (the mod waits 1 s between pings), players per
  party and number of marks.
- **When a player leaves:** remove their marks and hand leadership to someone else still online.
- **One connection per player:** close older sockets of the same UUID with `4000`.
- **Admin panel:** lock it after repeated wrong passwords, and keep tokens short-lived.

### What to store

Only what has to survive a restart:

- **Whitelist:** name → key hash, bound UUID.
- **Per party:** leader, kicked UUIDs, marks, focus, rally point, current ready check.

Positions, pings and chat are only passed through, never stored. Don't log IP addresses.

## Limits

### Cloudflare free plan

Approximate limits at the time of writing; check [Cloudflare's pricing page](https://developers.cloudflare.com/workers/platform/pricing/)
for current numbers.

| | Free plan, per day | What uses it |
|---|---|---|
| Worker requests | 100,000 | creating/joining parties, invites, panel |
| Durable Object requests | 100,000 | WebSocket messages count **20 to 1**, so ~2 million party messages |
| Durable Object storage | 5 GB total, ~100,000 row writes | marks, rally, focus, whitelist, activity log |

Example: 10 players, ~14 h a day, works out to roughly **30,000 requests a day**, about a third of the limit.
If a limit is hit, the relay stops answering until the daily reset (00:00 UTC). Nothing is charged, and
Minecraft itself is not affected.

### Limits built into the relay

| Limit | Value | When it's hit |
|---|---|---|
| Message size | 512 bytes | connection closed (`4009`) |
| Messages per connection | 12 per second | connection closed (`4008`) |
| Pings | 1 per 0.7 s per player (death pings exempt) | extra pings dropped |
| Players per party | 30 | `403` party full |
| Marks per party | 30 | oldest mark dropped |
| Chat message | 256 characters | cut off |
| Ready check | 30 s | answers after that are ignored |
| Wrong panel passwords | 5 tries, then locked 10 min | `429` |
| Panel login | valid 1 hour | log in again |
| Activity log | last 300 entries | oldest dropped |

### Limits in the mod

- **Outlines** check line of sight with 3 rays to the target, so at block edges they may show a moment early
  or late.
- **Revenge mark** needs the killer's name in the death message to match the tab list exactly. Nicknamed
  players, mobs and custom death messages aren't marked.
- **Kill feed** credits a kill to whoever last hit that player within 5 s, which isn't always the server's
  kill credit.
- **Fighting X** only knows enemies *you* hit, not who is hitting you.
- **Shared coordinates and pings** only show for teammates in the same world (same server, subserver and
  dimension).
- **The marked players panel** has no scrolling. With very many marks the lowest rows are cut off.
- **Updates** install when Minecraft closes, so they take effect on the next start.

### Testing

Run it locally with `npx wrangler dev`, then use two Minecraft clients (or a small WebSocket script) and walk
through: join with a bad key (refused), create and join a party, move, ping, mark, chat, kick, and leaving.
