# Setting up a relay server

The relay is a small Cloudflare Worker that passes party data between crew members. Each crew runs its own
relay. Its code isn't in this repo, so ask the maintainer for the relay files: `worker.js`, `panel.html` and
`wrangler.jsonc`.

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
