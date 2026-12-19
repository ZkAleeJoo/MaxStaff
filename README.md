<div align="center">
  <h1>MaxStaff - Official Wiki</h1>
  <p>
    <img src="https://img.shields.io/badge/version-2.0.2-blue" alt="Version">
    <img src="https://img.shields.io/badge/Java-21%20%7C%2025-red" alt="Java 21 or 25, depending on the server">
    <img src="https://img.shields.io/badge/Paper-1.21--26.4-green" alt="Paper 1.21 to 26.4">
    <img src="https://img.shields.io/badge/Languages-EN_|_ES-blue" alt="Languages">
  </p>
</div>

Welcome to the official **MaxStaff** Wiki! 
MaxStaff is an advanced moderation plugin designed for Minecraft servers. Built natively for PaperMC and compatible with the multi-threading architecture of Folia, it provides a complete suite of moderation tools, including sanction systems, staff mode, anti-xray detection, and cross-server synchronization via MySQL databases.

---

## Table of Contents
1. [Main Features](#1-main-features) 
2. [Installation Guide](#2-installation-guide)
   - [Server compatibility](#server-compatibility)
3. [Configuration Files](#3-configuration-files)
4. [Commands List](#4-commands-list)
5. [Permission Nodes](#5-permission-nodes)
6. [PlaceholderAPI Variables](#6-placeholderapi-variables)
7. [Modules and Systems Details](#7-modules-and-systems-details)
   - [Removing warnings](#removing-warnings)
8. [Discord Integration Guide](#8-discord-integration-guide)

---

## 1. Main Features
* **Complete Staff Mode:** Customizable tool inventory (Freeze, Sanction, Vanish, Fly Mode, etc.).
* **Advanced Sanctions System** — Issue bans, mutes, kicks, warnings and IP bans. Review a player's record with `/history` and [remove recent warnings](#removing-warnings) with `/unwarn`.
* **Multi-Server Synchronization (MySQL):** Share punishment history, active mutes, and Vanish states across your network (BungeeCord/Velocity).
* **Smart Anti-Xray System:** Configurable mining alerts based on time and session thresholds to avoid chat spam.
* **Client Tracker:** Detects if players join with modified clients (LunarClient, LabyMod, PvPLounge, etc.) by intercepting the "Brand" packet.
* **Discord Integration:** Sends sanction logs, server reports, and staff chat directly to Discord webhooks.
* **Alt Account Tracking:** Detects multiple accounts playing from the same IP address.
* **Death Revive:** Restores the exact inventory and experience of players who have recently died.
* **Multi-Language Support:** English and Spanish files integrated by default.

---

## 2. Installation Guide

### Prerequisites
1. Use **Java 21** for Minecraft 1.21.x and **Java 25** for 26.1 through 26.4. See [Paper's Java requirements](https://docs.papermc.io/paper/getting-started/#requirements).
2. **Paper** for Minecraft Java Edition **1.21 through 26.4** or a compatible fork. See the [tested versions](#server-compatibility) below.
3. *(Optional)* **MySQL** database to enable network synchronization.
4. *(Optional)* **PlaceholderAPI** to use variables in other plugins or scoreboards.

### Server compatibility

MaxStaff 2.0.2 targets [Minecraft Java Edition 26.4](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4) and keeps the [minimum plugin API](https://docs.papermc.io/paper/dev/plugin-yml/#api-version) at `1.21`. Maven uses JDK 25 and `io.papermc.paper:paper-api:26.4.build.70-alpha`. It generates Java 21 bytecode so older Paper servers can load the same JAR. The server provides the API at runtime.

| Server | Minecraft | Java | Checks |
| :--- | :--- | :--- | :--- |
| Paper | 26.4 [build 70](https://fill.papermc.io/v3/projects/paper/versions/26.4/builds/70) (alpha) | 25 | YAML and MySQL 8.4.7, console and player commands, permissions, tab completion, history GUI, PlaceholderAPI, reload, restart and MySQL write failure |
| Paper | 26.1.2, 26.2, 26.3 | 25 | Console commands, YAML history and reload |
| Paper | 1.21, 1.21.11 | 21 | Console commands, YAML history and reload |
| Purpur | 26.4 [build 2665](https://api.purpurmc.org/v2/purpur/26.4/2665) (experimental) | 25 | Console commands, YAML history and reload |
| Folia | 26.3 build 30 | 25 | Console commands, YAML history and reload |
| Folia | 1.21.11 build 14 | 21 | Console commands, YAML history and reload |
| Folia | 26.4 | — | Pending a [public Folia build](https://fill.papermc.io/v3/projects/folia) |

These checks cover the warning workflow on the listed builds. The Paper 26.4 player test used YAML, PlaceholderAPI 2.12.3 and a 1.20.4 test client through ViaVersion and ViaBackwards. All three plugins are optional. Test the alpha server build on a copy of your server before upgrading production.

### Installation Steps
1. Download the most recent compiled `.jar` file from the official Download page.
2. Place `MaxStaff-2.0.2.jar` in your server's `plugins/` folder.
3. Start the server for the first time to generate the default configuration files.
4. *(Optional)* Navigate to `plugins/MaxStaff/config.yml` to configure your MySQL database connection (ideal if you use BungeeCord/Velocity).
5. Restart the server after changing the storage backend. Use `/maxstaff reload` for message and module changes.

**Upgrading an existing server** — Stop the server, back up `plugins/MaxStaff/` and your database, replace the old JAR and restart. Keep your current storage settings. The warning command uses the existing records and requires no schema migration. MaxStaff adds missing message keys to the selected language file and preserves custom translations.

To build from source with Maven and JDK 25, run `mvn clean verify`. Install `target/MaxStaff-2.0.2.jar` and leave the `original-` JAR in the build directory.

---

## 3. Configuration Files

MaxStaff generates multiple files within the `plugins/MaxStaff/` directory. Each file has a specific purpose:

### `config.yml`
This is the main file where the general behavior of the plugin is defined:
* **Modules:** Allows disabling entire systems under the `modules:` section (e.g., setting `anti-xray: false` if you use an external alternative).
* **Database:** Change `database.enabled` to `true` and configure your credentials to connect to MySQL. It is imperative to configure a unique `server-id` for each server in the network to avoid data conflicts.
* **Language:** In the `general.language` section, set `"es"` for Spanish or `"en"` for English.
* **Anti-Xray:** Define monitored blocks and alert thresholds per time window and per session.
* **Command Spy:** Configure sensitive commands that must be hidden to protect user privacy (e.g., /login passwords).

### `discord.yml`
Links your Staff actions to your Discord server. Supports multiple channels for different types of notifications (Reports, Sanctions, Staff Chat). To use it, enable the desired option and insert your Webhook URL.

### `lang/` Directory (`messages_en.yml` and `messages_es.yml`)
These files contain all text strings, prefixes, and messages sent by the plugin. They can be fully customized (colors, formats, and translations).

---

## 4. Commands List

### Moderation Commands
| Command | Aliases | Description |
| :--- | :--- | :--- |
| `/maxstaff` | `/as` | Main command for plugin information and reloads. |
| `/staff` | `/s`, `/staffmode` | Toggles Staff Mode on or off. |
| `/ban <player> [time] [reason]` | - | Applies a temporary or permanent ban to a player. |
| `/mute <player> [time] [reason]` | - | Mutes a player's chat temporarily or permanently. |
| `/kick <player> [reason]` | - | Kicks a player from the server. |
| `/warn <player> [reason]` | - | Issues a formal warning to a player. |
| `/unwarn <player> [amount]` | - | Removes the most recent warning by default. [See examples](#removing-warnings). |
| `/history <player>` | - | Opens a visual menu showing the sanction history. |
| `/sanction <player>` | - | Opens the advanced sanctions GUI menu. |
| `/silent <command>` | - | Executes a punishment (ban, mute) without announcing the message in public chat. |
| `/ban-ip <ip/player>` | - | Permanently bans an IP address. |
| `/tempban-ip <ip/player>` | - | Temporarily bans an IP address. |
| `/unban <player>` | - | Removes a player's ban. |
| `/unmute <player>` | - | Removes a player's chat mute. |
| `/unban-ip <ip>` | - | Removes an IP address ban. |

### Utility and Staff Commands
| Command | Aliases | Description |
| :--- | :--- | :--- |
| `/vanish` | `/v` | Enters hidden spectator mode (state persists between sessions). |
| `/freeze <player>` | `/ss` | Freezes a player for review (SS). |
| `/unfreeze <player>` | `/uss` | Unfreezes a player. |
| `/sc <message>` | `/staffchat` | Sends a message to the private administration team chat. |
| `/cmdspy` | - | Monitors user-executed commands in real-time. |
| `/chat` | - | Global chat administration options (Mute/Clear). |
| `/alts <player>` | `/accs` | Shows accounts associated by IP address to the specified player. |
| `/report <player> <reason>` | `/reportar` | Allows users to report inappropriate behavior. |
| `/invsee <player>` | - | Inspects another player's inventory in real-time. |
| `/revive <player>` | - | Restores the player's recent death state and inventory. |
| `/xray` | - | Menu to review players who have generated Anti-Xray alerts. |
| `/fly [speed]` | - | Toggles flight mode or sets flight speed (0.1 - 1.0). |
| `/gamemode` | `/gm` | Interactive game mode selector via GUI. |

---

## 5. Permission Nodes

MaxStaff's permission system is detailed, designed to maintain a strict hierarchy.

| Permission Node | Default Value | Description |
| :--- | :--- | :--- |
| `maxstaff.admin` | `op` | Full access to MaxStaff and all administrative commands. |
| `maxstaff.command.staff` | `op` | Allows the use of the `/staff` command to enter moderator mode. |
| `maxstaff.punish.ban` | `op` | Allows the use of `/ban` and `/tempban`. |
| `maxstaff.punish.mute` | `op` | Allows the use of `/mute` and `/tempmute`. |
| `maxstaff.punish.kick` | `op` | Allows the use of `/kick`. |
| `maxstaff.punish.warn` | `op` | Allows the use of `/warn`. |
| `maxstaff.punish.unwarn` | `op` | Allows removing warnings with `/unwarn`. Included in `maxstaff.admin`. |
| `maxstaff.punish.unban` | `op` | Allows the use of `/unban`. |
| `maxstaff.punish.unmute` | `op` | Allows the use of `/unmute`. |
| `maxstaff.punish.banip` | `op` | Allows the use of `/ban-ip` and `/tempban-ip`. |
| `maxstaff.punish.unbanip`| `op` | Allows the use of `/unban-ip`. |
| `maxstaff.history` | `op` | Allows viewing sanction history via `/history`. |
| `maxstaff.punish` | `op` | Allows opening the advanced menu using `/sanction`. |
| `maxstaff.sanctions.list`| `op` | Allows viewing active bans using `/sanction list`. |
| `maxstaff.punish.silent` | `op` | Allows executing silent punishments via `/silent`. |
| `maxstaff.punish.override`| `op` | Allows bypassing protection checks and sanctioning other Staff members. |
| `maxstaff.punish.protected`| `false` | Protects the player from being sanctioned by lower-ranking Staff members. |
| `maxstaff.vanish` | `op` | Allows the use of the `/vanish` command. |
| `maxstaff.see.vanish` | `op` | Allows viewing other Staff members who are in Vanish mode. |
| `maxstaff.vanish.join` | `false` | Automatically enables Vanish mode upon joining the server. |
| `maxstaff.staffchat` | `op` | Allows reading and writing in the Staff chat. |
| `maxstaff.cmdspy` | `op` | Allows using `/cmdspy` to audit user commands. |
| `maxstaff.cmdspy.raw` | `false` | *(Critical)* Allows viewing sensitive arguments and uncensored passwords in `/cmdspy` logs. |
| `maxstaff.cmdspy.raw.owners`| `op` | Grouping node intended exclusively for owners, includes access to raw cmdspy. |
| `maxstaff.chat.admin` | `op` | Allows muting and clearing the global chat. |
| `maxstaff.gamemode` | `op` | Allows using the `/gm` menu. |
| `maxstaff.alts` | `op` | Allows the use of the alternate account tracking system. |
| `maxstaff.alts.override` | `op` | Allows viewing alternate accounts of hierarchically protected players. |
| `maxstaff.alts.protected`| `false` | Hides the player's alternate accounts from lower-ranking Staff scrutiny. |
| `maxstaff.freeze` | `op` | Allows the use of `/freeze` and `/unfreeze`. |
| `maxstaff.report` | `true` | Allows players to execute `/report` (Granted to all by default). |
| `maxstaff.report.notify` | `op` | Allows Staff to receive real-time notifications about new reports. |
| `maxstaff.report.bypass` | `op` | Allows bypassing cooldowns when sending reports. |
| `maxstaff.invsee` | `op` | Allows the use of `/invsee`. |
| `maxstaff.revive` | `op` | Allows the use of `/revive` to restore inventories lost upon death. |
| `maxstaff.fly` | `op` | Allows the use of `/fly` and modifying its speed. |
| `maxstaff.client.notify` | `op` | Allows receiving notifications when modified client usage is detected. |
| `maxstaff.antixray.alert`| `op` | Allows receiving real-time Anti-Xray system notifications. |
| `maxstaff.antixray.bypass`| `false` | Prevents the Anti-Xray system from generating mining alerts for this player. |

---

## 6. PlaceholderAPI Variables

If PlaceholderAPI is installed on the server, MaxStaff exposes the following variables for integration into scoreboards, chats, and other compatible plugins.

* `%maxstaff_in_staff_mode%` - Returns the current Staff Mode state (true/false).
* `%maxstaff_vanished%` - Returns the current Vanish mode state (true/false).
* `%maxstaff_frozen%` - Returns whether the player is currently frozen (true/false).
* `%maxstaff_is_spy%` - Returns whether the player has CommandSpy enabled (true/false).
* `%maxstaff_warn_count%` - Returns the number of warnings remaining in the player's history.
* `%maxstaff_ban_count%` - Returns the total number of bans issued to the player.
* `%maxstaff_mute_count%` - Returns the total number of mutes issued to the player.
* `%maxstaff_kick_count%` - Returns the total number of kicks issued to the player.
* `%maxstaff_total_punishments%` - Counts bans, mutes and kicks. Warnings have their own counter.
* `%maxstaff_playtime%` - Returns the player's formatted playtime (e.g., `12h 30m`).

*(Note: The output text for boolean variables (true/false) can be configured in the corresponding section of `config.yml`).*

---

## 7. Modules and Systems Details

### Removing warnings

Use `/unwarn <player> [amount]` in game or `unwarn <player> [amount]` in the server console. Enter the player's full Java username. Matching ignores case. Offline players must already be known to MaxStaff.

| Example | Result |
| :--- | :--- |
| `/unwarn Alex` | Removes Alex's newest warning. |
| `/unwarn Alex 2` | Removes up to two warnings, newest first. If only one exists, the command reports one removal. |
| `/unwarn Alex 0` | Rejects the amount and leaves the history unchanged. Only positive whole numbers are valid. |

Grant `maxstaff.punish.unwarn` separately from `maxstaff.punish.warn`. Use `/maxstaff debugperm Moderator unwarn` to check an online moderator's permissions. The command requires `modules.punishments: true`. Add `unwarn` to `modules.disable-commands` to disable just this command.

The command removes warning records and their reasons from `data.yml` or the shared MySQL history. It reports the actual number removed to the sender and logs successful removals to the console. If no warnings are found, nothing changes. Reopen `/history Alex` to see the updated count and details. With PlaceholderAPI installed, `%maxstaff_warn_count%` reflects the change on the next request.

Removing warnings leaves bans, mutes, kicks and other players' records intact. It does not undo or trigger automatic punishments. A new `/warn` can trigger a rule in `punishments.broadcasts.warns.thresholds` again when the count reaches its configured value.

Administrators can also use `/maxstaff take Alex WARN 2` in game. It applies the same removal rules. For custom messages, edit `unwarn-usage`, `unwarn-success`, `no-warnings` and `history-write-error` under `punishments.feedback` in `lang/messages_en.yml` or `lang/messages_es.yml`. The success message supports `{target}` and `{amount}`.

### Visual Freeze System (TextDisplay)
Unlike conventional freeze systems, the `/freeze` command invokes a text entity (TextDisplay) directly into the target user's field of view. This blocks all command entry, camera movement, and physical interaction.
* If the offender attempts to disconnect while the system is active, the plugin will execute an **Automatic Security Ban** (set to 7 days duration by default) for evasion.

### Privacy and Security (CommandSpy)
MaxStaff actively protects confidential information. When CommandSpy is enabled, sensitive commands defined in `config.yml` (such as AuthMe passwords or authentication tokens) are censored using a mask (e.g., `******`). This allows the moderation team to audit command usage without compromising user credentials. Only high-ranking staff with the `maxstaff.cmdspy.raw` permission can view the original arguments.

### Compact Inventory Inspection (InvSee)
The InvSee command generates a unified interface that renders the primary inventory, off-hand, and armor pieces simultaneously. This compact layout eliminates the need for secondary windows and facilitates quick reviews (ScreenShares).

### Restoration System (Death Revive)
The plugin stores the exact inventory state and experience every time a player dies. If a death occurs due to a technical server failure or unauthorized third-party intervention, the `/revive` command opens an interactive panel allowing a complete restoration of the lost inventory with a single click.

---

## 8. Discord Integration Guide

To configure `discord.yml` and connect MaxStaff to your Discord server, follow these steps to set up Webhooks:

1. **Open your Discord Server Settings**
   Go to **Server Settings** > **Integrations** > **Webhooks**.

2. **Create a New Webhook**
   Click on **New Webhook**. Name it (e.g., "MaxStaff") and select the channel where you want the notifications to appear (like `#staff-chat` or `#sanctions`).

3. **Copy the Webhook URL**
   Click the **Copy Webhook URL** button.

4. **Paste it into `discord.yml`**
   Open `plugins/MaxStaff/discord.yml` on your Minecraft server.
   Locate the module you want to enable (for example, `sanctions` or `staff-chat`) and paste the URL in the `webhook-url` field:
   ```yaml
   sanctions:
     enabled: true
     webhook-url: "https://discord.com/api/webhooks/your_webhook_url_here"
   ```

5. **Reload the Plugin**
   Save the file and run `/maxstaff reload` in your game or server console. Your Discord integration is now active!

---
> Need additional support? Join our **Discord Server** https://discord.gg/ym4x6jmSNh
