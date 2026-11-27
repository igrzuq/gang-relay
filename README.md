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

Running a crew yourself? See [RELAY.md](RELAY.md) to set up your own relay server (free Cloudflare plan).

## Commands

| Command | |
|---|---|
| `/crew key <key> <address>` | One-time setup (line from your admin) |
| `/crew create`, `/crew join <code>`, `/crew leave`, `/crew code` | Party |
| `/crew invite <name>`, `/crew accept` | Invite someone on your server |
| `/crew kick <name>`, `/crew leader <name>` | Leader only |
| `/crew rally`, `/crew rally here`, `/crew rally clear` | Leader's rally point |
| `/crew lowhp <hearts>` | Low-HP alert / help-ping threshold (default 3) |
| `/crew settings` | All options in one screen |
| `/crew targets` | Marked players panel: unmark targets even when you can't see them (yours, or anyone's if you're leader) |
| `/crew focus`, `/crew focus <name>`, `/crew focus clear` | Leader: make the enemy you're looking at (or by name) the crew's focus target (pulsing outline, only while in sight) |
| `/crew here` | Share your coordinates: a 60s waypoint for the crew plus a chat line you can click to copy |
| `/crew ready`, `/crew ready yes\|no` | Leader starts a 30s ready check; everyone answers |
| `/crew edit` | Move / resize the HUD boxes (party, targets, kill feed, party-chat label), marker size, ping text |
| `/crew size <0.2-2>`, `/crew pingtext on\|off`, `/crew hud on\|off`, `/crew sounds on\|off` | Display |
| `/crew panel` | Admin whitelist panel (admin only) |
| `/cc <message>` | Party chat |

## Keys (Options → Controls → Gang Relay)

| Default | |
|---|---|
| G (hold) | Ping wheel: while held, the mouse moves a dot up/right/down/left for enemy/go/retreat/defend instead of the camera; release to ping. You can keep walking, sprinting and jumping |
| V | Mark / unmark the enemy you're looking at. V at nobody = clear your marks |
| Y | Toggle all chat to party |
| H | Show / hide the gang HUD |
| F6 / F7 | Answer a ready check: ready / not ready |
| B | Focus target (leader): the enemy you're looking at. Again, or at nobody = clear focus |
| N | Rally point (leader): set where you look. Looking at the current rally = clear it |
| J | Share my coordinates |
| K | Clear: your marks, plus focus and rally if you're leader, and the pings on your screen (also `/crew clear`) |
| Right Shift | Settings |
| unbound | Separate ping keys, marked players panel, HUD layout editor |

Updating from 1.5.0 binds B / N / J / K / Right Shift once, unless you already use that key for something else.

## Automatic

- **Revenge mark:** when you die, the player the death message names as your killer gets marked in your colour. Turn it off in `/crew settings`.
- **Fighting X:** while you're hitting an enemy, your crew sees their name next to yours in the party sidebar.
- **AFK:** a teammate who hasn't moved, taken damage or fought for 2 minutes shows greyed out with "AFK" in the sidebar.
- **Offline:** teammates who disconnect stay in the sidebar as "offline 12m" for 30 minutes.
- **Teammate down:** a death marker stays at the spot for 30s, with its own sound; a crew kill plays a chime (sounds toggle in `/crew settings`).

## Building

`cd "Gang Relay" && ./gradlew build` → `build/libs/`. Needs JDK 25.

## Releasing

Bump `version` in `Gang Relay/gradle.properties`, commit, then `git tag v<version> && git push --tags`.
GitHub Actions builds and publishes the release; everyone's mod picks it up on next start.
