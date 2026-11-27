# Is this mod safe?

Short version: the mod only talks to two places, never touches your Minecraft login, and every release is
built by GitHub from the code in this repo. You can check all of that yourself below.

## What the mod sends, and where

| To | What | Why |
|---|---|---|
| Your crew's relay server (the address in the setup line your admin gives you; it isn't in this code) | Your Minecraft **name and UUID** (public info), your personal **gang key**, the **mod version** (so the admin can see who needs to update), and while in a party: your **position, health, max health, absorption, combat yes/no, the name of the enemy you last hit (for 8s), world ID**, plus pings, shared coordinates, marks (including the revenge mark on your killer), the leader's focus target, party chat and kill-feed lines you trigger | So your crew sees you on their HUD |
| `api.github.com` / `github.com` | Nothing about you; it only downloads the latest release of this repo | Auto-update |

The **world ID** is a short hash of server address + dimension + the world's hashed seed (which the server already
sends every client). It only lets teammates check "are we in the same world?"; the relay can't turn it back into a
server address. See `worldId()` in
[`GangRelayClient.java`](Gang%20Relay/src/main/java/dev/gangrelay/client/GangRelayClient.java).

That's every network call in the mod. They're all in two files: search for `http.send` and `newWebSocketBuilder` in
[`Relay.java`](Gang%20Relay/src/main/java/dev/gangrelay/client/Relay.java) and
[`Updater.java`](Gang%20Relay/src/main/java/dev/gangrelay/client/Updater.java).

## What it never does

- **Never reads your session/access token.** It doesn't call `getAccessToken()` or any Mojang login API. It can't log in as you.
  (Search the code for `AccessToken` or `sessionService`: zero results.)
- **Never sends enemy positions or anything you can't already see.** Only your own state and what you trigger.
- **Never reads files** other than its own config (`config/gang_relay.properties`, which holds your key and relay address) and its own jar when updating.
- **Never sends your IP or anything about your PC.** Like any website, the servers it connects to (the relay host and
  GitHub) see the IP your connection comes from. That's how the internet works, not something this mod adds.

The relay server itself is run by the crew admin and its code is not part of this repo. The table above is
everything the mod gives it, and you can confirm that in the code.

## Auto-update: what it does on your PC

1. On game start it asks GitHub for the latest release of `igrzuq/gang-relay`.
2. If it's newer, it downloads the jar and the `.sha256` file, and checks they match. If not, nothing is installed.
3. It saves the jar as `mods/gang_relay.jar.update` (Fabric ignores that name).
4. When you close Minecraft, it writes a tiny script to your temp folder that waits 3 seconds, deletes the old
   `gang_relay-*.jar`, renames the `.update` file to the new version, and deletes itself.
   (Windows doesn't allow replacing a jar while the game is using it.) The script is fully shown in `Updater.scheduleSwap`.

Turn it off with `auto_update=false` in `config/gang_relay.properties`.

## Verify a release yourself

Every release on the [Releases page](https://github.com/igrzuq/gang-relay/releases) is built by GitHub Actions
([`.github/workflows/release.yml`](.github/workflows/release.yml)) from the tagged source, not on anyone's PC.
The build is reproducible, so you can rebuild it and get the exact same file:

```sh
git clone https://github.com/igrzuq/gang-relay.git
cd "gang-relay/Gang Relay"
git checkout v1.5.0          # the release you want to check
./gradlew build              # needs JDK 25
sha256sum build/libs/gang_relay-1.5.0.jar
```

Compare that SHA-256 with the `.sha256` file on the release (and with the jar in your `mods` folder:
`certutil -hashfile gang_relay-1.5.0.jar SHA256` on Windows). Same hash = same code you just read.

## Found a problem?

Open an issue on this repo.
