# ShrubPost

Mail, parcels and a bounty board for [Paper](https://papermc.io) servers. All of it works while players are offline.

[![Packing diamonds, bread and a pickaxe into a parcel and sending it](docs/film.gif)](https://tann2019.github.io/shrub-post/)

**[Try the interactive guide](https://tann2019.github.io/shrub-post/)**, with a parcel you can pack and a calculator for who gets paid what.

## Install

1. Download the jar from [Releases](https://github.com/Tann2019/shrub-post/releases/latest).
2. Put it in your server's `plugins` folder and restart.

It needs Paper 26.3 and Java 25. Players don't install anything.

## How it works

- **Letters:** `/mail send Steve see you at spawn`. Steve sees it now, or when they next log in.
- **Parcels:** `/mail parcel Steve` opens a menu. Click items to pack them, then send. Steve collects them from `/mail`.
- **Bounties:** `/bounty post 64 copper_ingot` asks for something and holds the reward you put up. Anyone can deliver part or all of it and is paid their share on the spot. What they bring lands in your mailbox.

Nothing gets lost along the way: closing a menu, logging out or a server stop gives items back, a full inventory sends payment to your mailbox, and a cancelled or expired bounty returns whatever wasn't paid out.

## Commands

| Command | Who | What it does |
| --- | --- | --- |
| `/mail` | everyone | Opens your mailbox |
| `/mail send <player> <message>` | everyone | Sends a letter |
| `/mail parcel <player> [note]` | everyone | Packs and sends items |
| `/mail read` | everyone | Prints unread letters in chat |
| `/bounty` | everyone | Opens the board |
| `/bounty post <amount> [item]` | everyone | Posts a bounty (no item = the one in your hand) |
| `/bounty cancel <number>` | poster, admins | Cancels a bounty |
| `/bounty reload` | admins | Reloads `config.yml` |
| `/bounty selftest` | admins | Checks the payout sums, item matching and saving |

Permissions: `shrubpost.mail` and `shrubpost.bounty` (everyone), `shrubpost.admin` (ops).

## Settings

`plugins/ShrubPost/config.yml` has limits for letters, parcels and bounties, how long a bounty stays open, and whether to announce them.

To post to Discord, paste a webhook URL (channel settings > Integrations > Webhooks) into `discord-webhook` in `plugins/ShrubPost/config.yml`. Keep the URL secret: anyone who has it can post in that channel. If you leave it blank and run the [Discord Statusbot](https://modrinth.com/plugin/discord-statusbot) plugin, messages go out through that bot instead.

## For other plugins

`ShrubPost.get().sendParcel(uuid, "From", "Note", items)` puts items in a player's mailbox. [ShrubGoals](https://github.com/Tann2019/shrub-goals) pays its rewards this way.

## Build it yourself

With JDK 25:

```sh
./gradlew build
```

The jar ends up in `build/libs`.

## Credits

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.

[MIT licence](LICENSE)
