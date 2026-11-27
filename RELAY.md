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

- A free [Cloudflare](https://dash.cloudflare.com/sign-up) account
- [Node.js](https://nodejs.org) 20 or newer
- Your Minecraft UUID (look up your name on [namemc.com](https://namemc.com) or [mcuuid.net](https://mcuuid.net))

## 1. Get the files ready

Put the three relay files in one folder, then run this in that folder:

```sh
npm install wrangler --save-dev
npx wrangler login        # opens the browser, log in to Cloudflare and allow access
```

## 2. Configure

Open `wrangler.jsonc` and change two things:

```jsonc
{
  "name": "my-crew-relay",                          // any name; it becomes part of the address
  "vars": { "ADMIN_UUID": "<your uuid, no dashes>" } // the account that may open the admin panel from in game
  // leave everything else as it is
}
```

Pick a name that doesn't already exist in your Cloudflare account. Deploying with the name of an existing
Worker **replaces** it.

## 3. Set the admin password

This is the password for the web panel. Type it when asked. It's stored encrypted at Cloudflare and never
appears in any file:

```sh
npx wrangler secret put ADMIN_PASSWORD
```

## 4. Deploy

```sh
npx wrangler deploy
```

It prints the relay's address (`https://<name>.<your-subdomain>.workers.dev`). That address is the only
thing your crew's mods connect to. Keep it inside the crew: the panel's setup lines already contain it, so you
never need to post it anywhere.

## 5. Add your crew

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
