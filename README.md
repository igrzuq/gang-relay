# Gang Relay

Client-side Fabric mod (Minecraft 26.1.2) for crews that play PvP together: party HUD, pings, party chat and
line-of-sight target marks, shared through your crew's relay server.

Only your own team's data is shared. No enemy positions, no radar. See [SECURITY.md](SECURITY.md) for exactly
what is sent and how to verify a release.

## Install

1. Fabric Loader + Fabric API for 26.1.2.
2. Download the jar from [Releases](https://github.com/igrzuq/gang-relay/releases) into your `mods` folder.
   After that it updates itself.
3. Ask your crew admin for your setup line and paste it in game: `/crew key <key> <address>`.

## Commands

| Command | |
|---|---|
| `/crew key <key> <address>` | One-time setup (line from your admin) |
| `/crew create`, `/crew join <code>`, `/crew leave`, `/crew code` | Party |
| `/crew invite <name>`, `/crew accept` | Invite someone on your server |
| `/crew kick <name>`, `/crew leader <name>` | Leader only |
| `/crew rally`, `/crew rally here`, `/crew rally clear` | Leader's rally point |
| `/crew lowhp <hearts>` | Low-HP alert / help-ping threshold (default 3) |
| `/crew edit` | Move / resize the HUD boxes (party, targets, kill feed, party-chat label), marker size, ping text |
| `/crew size <0.2-2>`, `/crew pingtext on\|off`, `/crew hud on\|off`, `/crew sounds on\|off` | Display |
| `/crew panel` | Admin whitelist panel (admin only) |
| `/cc <message>` | Party chat |

## Keys (Options → Controls → Gang Relay)

| Default | |
|---|---|
| G (hold) | Ping wheel: move the cursor up/right/down/left for enemy/go/retreat/defend, release to ping (camera stays still) |
| V | Mark / unmark the enemy you're looking at. V at nobody = clear your marks |
| Y | Toggle all chat to party |
| H | Show / hide the gang HUD |
| unbound | Separate ping keys, set rally point |

## Building

`cd "Gang Relay" && ./gradlew build` → `build/libs/`. Needs JDK 25.

## Releasing

Bump `version` in `Gang Relay/gradle.properties`, commit, then `git tag v<version> && git push --tags`.
GitHub Actions builds and publishes the release; everyone's mod picks it up on next start.
