# LifestealRaid
Paper 26.3 claiming + raiding plugin. Requires Java 25 on the server.
Push to GitHub -> Actions tab -> latest run -> download artifact `LifestealRaid-jar`.

## Raid items (`/raidgive <player> <item> [amount]`)
| Item | What it does |
|---|---|
| `claim_chest` | Claims the chunk. Right-click: team, expansion, shield, claim info, Artifacts. |
| `creeper_charge` | Physics-free, 2.5s fuse, 8-block blast. Clears soft blocks; 4 destroy a Claim Chest. |
| `raid_tnt` | Physics-free, 5-block breach blast. Cannot be used in your own claim. |
| `cannon` | Chest block with a 2.75-block hitbox and a hologram (1000 HP). Right-click with a Cannon Round to fire the way it faces (10s cooldown), shift-right-click to rotate, hit it to damage it. Owner team breaks it to pick it up. |
| `cannon_round` | Cannon ammo. |
| `claim_finder` | 5 uses. Outside claims: launches an eye toward the nearest base within 15 chunks and prints Leader/Power/Claim Size/Shield. Inside a claim: highlights the Claim Chest through walls for 15s. |
| `ravager_ram` | Rideable ravager (W to ram, Space to jump). Damages blocks in front, takes 2 HP per block broken. |
| `raid_sponge` | Clears water 5x5x5 for 2 minutes, then puts it back. |
| `lockpick`, `raid_claim` | Unchanged. |
| `hermes_artifact` | Legendary. In the Claim Chest's Artifacts: flight inside your claim, removed in combat / during raids. |
| `fertilizer_artifact` | Common. 2x crop growth in the claim. |
| `spelunker_artifact` | Common. Permanent Haste II for members while in the claim. |
| `iron_golem_spawner`, `husk_spawner`, `creeper_spawner`, `cave_spider_spawner`, ... | Stackable spawners (right-click a placed one of the same type). Mining rolls `spawners.break-chance`. |

All numbers are in `config.yml`. Data files: `claims.yml`, `cannons.yml`, `spawners.yml`.

## Raid team commands

| Command | What it does |
|---|---|
| `/raidteam` | Team overview: online/offline members, combat timers, Power, shield, raid status, Raid Claim base |
| `/raidteamchest` | Shared 27-slot Team Chest (not while combat tagged). Drops at the Claim Chest if the claim is destroyed |
| `/raidclaimchest` | 27-slot chest at your Raid Claim base (stand inside the base). Moves into the Team Chest when the base expires |
| `/raidclaim` | "Go to Claim" menu: teleport to your claim or Raid Claim base after a 10s warmup (cancelled by moving, damage or combat) |
| `/raidclaimchat [message]` (`/rcc`) | Message your team; with no message, toggles team chat |
