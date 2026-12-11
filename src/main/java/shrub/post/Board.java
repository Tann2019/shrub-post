package shrub.post;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/** /bounty: post a request with a reward held by the board, deliver to other people's requests. */
final class Board {
    private static final int PAGE = 45;
    private static final long DAY = 24L * 3600 * 1000;

    private final ShrubPost plugin;
    private List<String> itemIds;

    Board(ShrubPost plugin) { this.plugin = plugin; }

    private void say(CommandSender to, Component msg) { to.sendMessage(Component.text("✪ ", Ui.BOUNTY).append(msg)); }

    private Store store() { return plugin.store(); }

    // ------------------------------------------------------------------ commands

    void command(CommandSender s, String[] args) {
        String sub = args.length == 0 ? "open" : args[0].toLowerCase(Locale.ROOT);
        boolean admin = s.hasPermission("shrubpost.admin");
        switch (sub) {
            case "open", "board" -> {
                if (s instanceof Player p) openBoard(p, 0, false);
                else list(s);
            }
            case "list" -> list(s);
            case "post" -> {
                if (!(s instanceof Player p)) { s.sendMessage("Players only."); return; }
                post(p, args);
            }
            case "cancel" -> {
                Store.Bounty b = args.length > 1 ? bountyArg(args[1]) : null;
                if (b == null || !b.open()) { say(s, Component.text("No open bounty #" + (args.length > 1 ? args[1] : "?") + ". /bounty list shows them.", NamedTextColor.RED)); return; }
                boolean mine = s instanceof Player p && b.poster.equals(p.getUniqueId().toString());
                if (!mine && !admin) { say(s, Component.text("That's not your bounty.", NamedTextColor.RED)); return; }
                close(b, Store.Bounty.CANCELLED, mine ? null : s.getName());
                say(s, Component.text("Bounty #" + b.id + " cancelled.", NamedTextColor.YELLOW));
            }
            case "reload" -> {
                if (!admin) { plugin.noPerm(s); return; }
                plugin.reloadConfig();
                s.sendMessage("ShrubPost settings reloaded.");
            }
            case "selftest" -> {
                if (!admin) { plugin.noPerm(s); return; }
                new SelfTest(plugin).run(s);
            }
            default -> help(s, admin);
        }
    }

    private Store.Bounty bountyArg(String a) {
        try { return store().bounty(Integer.parseInt(a.replace("#", ""))); } catch (NumberFormatException e) { return null; }
    }

    private void help(CommandSender s, boolean admin) {
        s.sendMessage(Component.text("Bounty board", Ui.BOUNTY).append(Component.text(" - ask for items, pay with items", NamedTextColor.GRAY)));
        s.sendMessage(Component.text(" /bounty", NamedTextColor.WHITE).append(Component.text("  open the board and deliver to bounties", NamedTextColor.GRAY)));
        s.sendMessage(Component.text(" /bounty post <amount> [item]", NamedTextColor.WHITE).append(Component.text("  ask for something (no item = what you're holding)", NamedTextColor.GRAY)));
        s.sendMessage(Component.text("   amounts like 64, or 3s for three stacks", NamedTextColor.DARK_GRAY));
        s.sendMessage(Component.text(" /bounty list", NamedTextColor.WHITE).append(Component.text("  open bounties in chat", NamedTextColor.GRAY)));
        s.sendMessage(Component.text(" /bounty cancel <#>", NamedTextColor.WHITE).append(Component.text("  take your bounty down", NamedTextColor.GRAY)));
        if (admin) s.sendMessage(Component.text(" admin: /bounty cancel <#> (anyone's)  /bounty reload  /bounty selftest", NamedTextColor.DARK_GRAY));
    }

    List<String> complete(CommandSender s, String[] args) {
        String a = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> opts = new ArrayList<>();
        if (args.length == 1) {
            opts.addAll(List.of("post", "list", "cancel"));
            if (s.hasPermission("shrubpost.admin")) opts.addAll(List.of("reload", "selftest"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("post")) {
            opts.addAll(List.of("1", "16", "32", "64", "2s", "5s"));
        } else if (args.length == 3 && args[0].equalsIgnoreCase("post")) {
            opts.add("hand");
            for (String id : itemIds()) if (id.startsWith(a) || id.startsWith("minecraft:" + a)) { opts.add(id); if (opts.size() > 60) break; }
            return opts;
        } else if (args.length == 2 && args[0].equalsIgnoreCase("cancel")) {
            for (Store.Bounty b : store().openBounties()) {
                if (s.hasPermission("shrubpost.admin") || (s instanceof Player p && b.poster.equals(p.getUniqueId().toString()))) opts.add(String.valueOf(b.id));
            }
        }
        opts.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(a));
        return opts;
    }

    private List<String> itemIds() {
        if (itemIds == null) {
            itemIds = new ArrayList<>();
            for (Material m : Material.values()) if (m.isItem() && !m.isAir() && !m.isLegacy()) itemIds.add(m.getKey().getKey());
            Collections.sort(itemIds);
        }
        return itemIds;
    }

    private void list(CommandSender s) {
        List<Store.Bounty> open = store().openBounties();
        if (open.isEmpty()) { say(s, Component.text("No open bounties.", NamedTextColor.GRAY)); return; }
        say(s, Component.text(open.size() + " open " + (open.size() == 1 ? "bounty" : "bounties") + ":", NamedTextColor.WHITE));
        for (Store.Bounty b : open) {
            s.sendMessage(Component.text(" #" + b.id + " ", NamedTextColor.DARK_GRAY)
                    .append(Items.amount(b.needed(), b.wanted()).color(NamedTextColor.WHITE))
                    .append(Component.text(" for ", NamedTextColor.GRAY))
                    .append(Items.list(b.rewardLines(true)).color(Ui.BOUNTY))
                    .append(Component.text(" · " + b.posterName + " · closes in " + Ui.span(b.expires - System.currentTimeMillis()), NamedTextColor.GRAY)));
        }
        if (s instanceof Player) s.sendMessage(Component.text(" ").append(Ui.button("Open board", "/bounty", Ui.BOUNTY)));
    }

    // ------------------------------------------------------------------ posting

    private void post(Player p, String[] args) {
        if (args.length < 2) { say(p, Component.text("/bounty post <amount> [item] - e.g. /bounty post 64 copper_ingot", NamedTextColor.GRAY)); return; }
        ItemStack template;
        if (args.length < 3 || args[2].equalsIgnoreCase("hand")) {
            ItemStack held = p.getInventory().getItemInMainHand();
            if (held.isEmpty()) { say(p, Component.text("Hold the item you want, or name it: /bounty post 64 copper_ingot", NamedTextColor.RED)); return; }
            template = Items.template(held);
        } else {
            Material m = Items.material(args[2]);
            if (m == null) { say(p, Component.text("There's no item called " + args[2] + ".", NamedTextColor.RED)); return; }
            template = ItemStack.of(m);
        }
        long amount = parseAmount(args[1], template.getMaxStackSize());
        long max = plugin.getConfig().getLong("bounty.max-amount", 3456);
        if (amount < 1 || amount > max) { say(p, Component.text("The amount has to be between 1 and " + max + ".", NamedTextColor.RED)); return; }
        int maxOpen = plugin.getConfig().getInt("bounty.max-open-per-player", 5);
        if (store().openCount(p.getUniqueId()) >= maxOpen) { say(p, Component.text("You already have " + maxOpen + " open bounties - cancel or finish one first.", NamedTextColor.RED)); return; }

        Component wanted = Items.amount(amount, template);
        List<Component> infoLore = new ArrayList<>();
        infoLore.add(Ui.plain("Wanted: ", NamedTextColor.GRAY).append(wanted.color(NamedTextColor.WHITE)));
        infoLore.add(Component.empty());
        infoLore.add(Ui.plain("Put the reward in the slots above:", NamedTextColor.GRAY));
        infoLore.add(Ui.plain("click items in your inventory", NamedTextColor.GRAY));
        infoLore.add(Ui.plain("(right-click puts in just one).", NamedTextColor.GRAY));
        infoLore.add(Component.empty());
        infoLore.add(Ui.plain("The board holds the reward and pays people", NamedTextColor.DARK_GRAY));
        infoLore.add(Ui.plain("as they deliver, even when you're offline.", NamedTextColor.DARK_GRAY));
        long days = plugin.getConfig().getLong("bounty.expire-after-days", 14);
        infoLore.add(Ui.plain("Unpaid reward comes back if it closes (" + days + " days).", NamedTextColor.DARK_GRAY));
        ItemStack info = Ui.relabel(template, Ui.plain("Your bounty", Ui.BOUNTY), infoLore);
        ItemStack confirm = Ui.item(Material.LIME_CONCRETE, Ui.plain("Post bounty", NamedTextColor.GREEN), "Puts it on the board for everyone.");

        new Staging(Component.text("Reward for ").append(wanted), info, confirm, (pl, items) -> {
            if (items.isEmpty() && plugin.getConfig().getBoolean("bounty.require-reward", true)) {
                pl.sendActionBar(Component.text("Add a reward first.", NamedTextColor.RED));
                return false;
            }
            if (store().openCount(pl.getUniqueId()) >= maxOpen) {
                say(pl, Component.text("You already have " + maxOpen + " open bounties.", NamedTextColor.RED));
                return false;
            }
            Store.Bounty b = new Store.Bounty();
            b.id = store().nextBountyId();
            b.poster = pl.getUniqueId().toString();
            b.posterName = pl.getName();
            b.wanted = Items.encode(template);
            b.amount = amount;
            b.created = System.currentTimeMillis();
            b.expires = b.created + days * DAY;
            for (Map.Entry<ItemStack, Long> e : Items.lines(items)) {
                Store.Reward r = new Store.Reward();
                r.item = Items.encode(e.getKey());
                r.total = r.left = e.getValue();
                b.rewards.add(r);
            }
            store().add(b);
            plugin.save();
            pl.saveData();
            Ui.done(pl);
            say(pl, Component.text("Bounty #" + b.id + " posted. You'll get the items in your mailbox as people deliver.", NamedTextColor.GREEN));
            announcePosted(b);
            return true;
        }).open(p);
    }

    /** "64", or "3s" for three stacks of the item. */
    static long parseAmount(String s, int stack) {
        try {
            String t = s.toLowerCase(Locale.ROOT);
            if (t.endsWith("s")) return Long.parseLong(t.substring(0, t.length() - 1)) * Math.max(1, stack);
            return Long.parseLong(t);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void announcePosted(Store.Bounty b) {
        if (plugin.getConfig().getBoolean("bounty.announce", true)) {
            Component line = Component.text(b.posterName + " posted a bounty: ", NamedTextColor.WHITE)
                    .append(Items.amount(b.amount, b.wanted()).color(NamedTextColor.WHITE))
                    .append(Component.text(" for ", NamedTextColor.GRAY))
                    .append(Items.list(b.rewardLines(false)).color(Ui.BOUNTY)).append(Component.text(" "))
                    .append(Ui.button("Open board", "/bounty", Ui.BOUNTY));
            for (Player p : Bukkit.getOnlinePlayers()) if (!p.getUniqueId().toString().equals(b.poster)) say(p, line);
        }
        if (plugin.getConfig().getBoolean("discord.bounties", true)) {
            plugin.discord().post("📌", b.posterName + " posted a bounty: " + Items.plainAmount(b.amount, b.wanted())
                    + " for " + Items.plain(Items.list(b.rewardLines(false))) + ". /bounty in game to deliver.");
        }
    }

    // ------------------------------------------------------------------ the board

    void openBoard(Player p, int page, boolean mine) {
        Menu menu = new Menu(6, Component.text("Bounty board"));
        renderBoard(menu, p, page, mine);
        menu.open(p);
    }

    private void renderBoard(Menu menu, Player p, int page, boolean mine) {
        menu.clear();
        String me = p.getUniqueId().toString();
        List<Store.Bounty> all = store().openBounties();
        if (mine) all.removeIf(b -> !b.poster.equals(me));
        int pages = Math.max(1, (all.size() + PAGE - 1) / PAGE);
        int pg = Math.min(page, pages - 1);
        for (int i = 0; i < PAGE && pg * PAGE + i < all.size(); i++) {
            Store.Bounty b = all.get(pg * PAGE + i);
            menu.set(i, icon(b, p), (pl, t) -> {
                Ui.click(pl);
                if (b.poster.equals(pl.getUniqueId().toString())) openManage(pl, b.id, false);
                else openDeliver(pl, b.id);
            });
        }
        if (all.isEmpty()) {
            menu.set(22, Ui.item(Material.PAPER, Ui.plain(mine ? "You have no open bounties" : "No bounties yet", NamedTextColor.GRAY),
                    "Post one with /bounty post <amount> [item]"), null);
        }
        ItemStack pane = Ui.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "));
        for (int i = PAGE; i < 54; i++) menu.set(i, pane, null);
        if (pg > 0) menu.set(45, Ui.item(Material.ARROW, Ui.plain("Previous page", NamedTextColor.WHITE)), (pl, t) -> renderBoard(menu, pl, pg - 1, mine));
        if (pg < pages - 1) menu.set(53, Ui.item(Material.ARROW, Ui.plain("Next page", NamedTextColor.WHITE)), (pl, t) -> renderBoard(menu, pl, pg + 1, mine));
        menu.set(47, Ui.item(Material.WRITABLE_BOOK, Ui.plain("Post a bounty", Ui.BOUNTY),
                "/bounty post <amount> [item]", "e.g. /bounty post 64 copper_ingot", "or hold the item: /bounty post 3s",
                "", "You choose the reward next; the board", "holds it and pays people as they deliver."), null);
        menu.set(49, Ui.item(mine ? Material.ENDER_EYE : Material.ENDER_PEARL, Ui.plain(mine ? "Showing: your bounties" : "Showing: all bounties", NamedTextColor.WHITE),
                "Click to show " + (mine ? "all bounties" : "only yours")), (pl, t) -> { Ui.click(pl); renderBoard(menu, pl, 0, !mine); });
        menu.set(51, Ui.item(Material.CHEST, Ui.plain("Mailbox", Ui.MAIL), "Deliveries for your bounties land here."),
                (pl, t) -> plugin.mailroom().openMailbox(pl, 0));
    }

    private ItemStack icon(Store.Bounty b, Player viewer) {
        List<Component> lore = new ArrayList<>();
        lore.add(Ui.plain(b.delivered > 0 ? "Still needed: " + b.needed() + " of " + b.amount : "Needed: " + b.amount, NamedTextColor.WHITE));
        lore.add(Ui.plain("Reward:", Ui.BOUNTY));
        for (Store.Reward r : b.rewards) {
            Component line = Ui.plain(Component.text("  ").append(Items.amount(r.total, r.item())), NamedTextColor.GRAY);
            if (r.left < r.total) line = line.append(Ui.plain(" (" + r.left + " left)", NamedTextColor.DARK_GRAY));
            lore.add(line);
        }
        if (!b.contributors.isEmpty()) {
            List<String> who = new ArrayList<>();
            for (Store.Contributor c : b.contributors.values()) who.add(c.name + " " + c.delivered);
            lore.add(Ui.plain("Delivered so far: " + String.join(", ", who), NamedTextColor.GRAY));
        }
        lore.add(Ui.plain("#" + b.id + " · " + b.posterName + " · closes in " + Ui.span(b.expires - System.currentTimeMillis()), NamedTextColor.DARK_GRAY));
        lore.add(Component.empty());
        if (b.poster.equals(viewer.getUniqueId().toString())) {
            lore.add(Ui.plain("Your bounty · click to manage", NamedTextColor.YELLOW));
        } else {
            int have = Items.count(viewer.getInventory(), b.wanted());
            lore.add(have > 0 ? Ui.plain("You have " + have + " · click to deliver", NamedTextColor.GREEN)
                    : Ui.plain("You have none · click for details", NamedTextColor.GRAY));
        }
        return Ui.relabel(b.wanted(), Ui.plain(Component.text("Wanted: ").append(Items.amount(b.amount, b.wanted())), Ui.BOUNTY), lore);
    }

    /** The reward items as icons in slots 9-17, so their real tooltips (enchantments...) show. */
    private void rewardRow(Menu menu, Store.Bounty b) {
        for (int i = 0; i < b.rewards.size() && i < 9; i++) {
            Store.Reward r = b.rewards.get(i);
            ItemStack shown = r.item();
            shown.setAmount((int) Math.max(1, Math.min(r.left, shown.getMaxStackSize())));
            List<Component> lore = new ArrayList<>();
            lore.add(Ui.plain("In the reward: " + r.total, NamedTextColor.GRAY));
            if (r.left < r.total) lore.add(Ui.plain("Still to pay out: " + r.left, NamedTextColor.GRAY));
            menu.set(9 + i, Ui.relabel(shown, Ui.plain(Items.describe(shown), Ui.BOUNTY), lore), null);
        }
        if (b.rewards.size() > 9) menu.set(17, Ui.item(Material.BUNDLE, Ui.plain("…and " + (b.rewards.size() - 8) + " more reward items", NamedTextColor.GRAY)), null);
    }

    // ------------------------------------------------------------------ delivering

    private void openDeliver(Player p, int id) {
        Store.Bounty b = store().bounty(id);
        if (b == null || !b.open()) { say(p, Component.text("That bounty has closed.", NamedTextColor.YELLOW)); openBoard(p, 0, false); return; }
        Menu menu = new Menu(3, Component.text("Deliver: ").append(Items.amount(b.needed(), b.wanted())));
        ItemStack pane = Ui.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "));
        for (int i = 0; i < 27; i++) menu.set(i, pane, null);
        ItemStack template = b.wanted();
        int have = Items.count(p.getInventory(), template);
        menu.set(4, Ui.relabel(template, Ui.plain(Component.text("Wanted: ").append(Items.amount(b.needed(), template)), Ui.BOUNTY), List.of(
                Ui.plain("You have " + have + " that count.", NamedTextColor.WHITE),
                Ui.plain("Names don't matter; it has to be undamaged,", NamedTextColor.DARK_GRAY),
                Ui.plain("empty, with the same enchantments.", NamedTextColor.DARK_GRAY),
                Ui.plain("Posted by " + b.posterName, NamedTextColor.DARK_GRAY))), null);
        rewardRow(menu, b);
        long all = Math.min(have, b.needed());
        int stack = Math.max(1, template.getMaxStackSize());
        if (all <= 0) {
            menu.set(20, Ui.item(Material.GRAY_DYE, Ui.plain("You have none to deliver", NamedTextColor.GRAY),
                    "Bring some in your inventory (not in shulkers)."), null);
        } else {
            menu.set(20, deliverButton(b, p, all, "Deliver " + all), (pl, t) -> deliver(pl, id, all));
            if (all > stack) menu.set(21, deliverButton(b, p, stack, "Deliver one stack (" + stack + ")"), (pl, t) -> deliver(pl, id, stack));
        }
        menu.set(24, Ui.item(Material.ARROW, Ui.plain("Back to the board", NamedTextColor.WHITE)), (pl, t) -> openBoard(pl, 0, false));
        menu.open(p);
    }

    private ItemStack deliverButton(Store.Bounty b, Player p, long n, String label) {
        String me = p.getUniqueId().toString();
        Store.Bounty sim = store().copy(b);
        Ledger.Shares s = Ledger.deliver(sim, me, p.getName(), n);
        List<Component> lore = new ArrayList<>();
        lore.add(Ui.plain(sim.open() && sim.delivered < sim.amount ? "You get now:" : "This finishes the bounty. You get:", NamedTextColor.GRAY));
        long[] mine = s.contributors.get(me);
        boolean any = false;
        for (int i = 0; i < b.rewards.size(); i++) {
            if (mine == null || mine[i] <= 0) continue;
            any = true;
            lore.add(Ui.plain(Component.text("  ").append(Items.amount(mine[i], b.rewards.get(i).item())), NamedTextColor.WHITE));
        }
        if (!any) lore.add(Ui.plain("  nothing yet - deliver more for a share", NamedTextColor.DARK_GRAY));
        if (sim.delivered < sim.amount) lore.add(Ui.plain("Leftover shares are settled when it finishes.", NamedTextColor.DARK_GRAY));
        return Ui.item(Material.LIME_CONCRETE, Ui.plain(label, NamedTextColor.GREEN), lore);
    }

    private void deliver(Player p, int id, long want) {
        Store.Bounty b = store().bounty(id);
        if (b == null || !b.open()) { say(p, Component.text("That bounty has closed.", NamedTextColor.YELLOW)); openBoard(p, 0, false); return; }
        String me = p.getUniqueId().toString();
        if (b.poster.equals(me)) return;
        ItemStack template = b.wanted();
        long n = Math.min(want, Math.min(b.needed(), Items.count(p.getInventory(), template)));
        if (n <= 0) { Ui.deny(p); openDeliver(p, id); return; }
        int taken = Items.take(p.getInventory(), template, (int) n);
        Ledger.Shares s = Ledger.deliver(b, me, p.getName(), taken);
        boolean finished = b.delivered >= b.amount;
        if (finished) { b.state = Store.Bounty.DONE; b.closed = System.currentTimeMillis(); }

        // the poster's items: into one parcel per bounty, so ten deliveries aren't ten parcels
        UUID poster = UUID.fromString(b.poster);
        Store.Mail parcel = store().bountyParcel(poster, b.id);
        List<String> names = new ArrayList<>();
        for (Store.Contributor c : b.contributors.values()) names.add(c.name);
        String note = "For your bounty of " + Items.plainAmount(b.amount, template) + ", from " + String.join(", ", names);
        List<ItemStack> delivered = Items.stacks(template, taken);
        if (parcel != null) {
            List<ItemStack> merged = new ArrayList<>();
            for (Map.Entry<ItemStack, Long> e : Items.lines(concat(parcel.stacks(), delivered))) merged.addAll(Items.stacks(e.getKey(), e.getValue()));
            parcel.setStacks(merged);
            parcel.text = note;
            parcel.sent = System.currentTimeMillis();
        } else {
            plugin.post(poster, null, "Bounty Board", note, delivered, b.id, false);
        }

        List<ItemStack> pay = payout(b, s.contributors.get(me));
        boolean overflow = plugin.give(p, pay, "your bounty reward");
        if (finished) payOthers(b, s, me, "Your share from " + b.posterName + "'s finished bounty");
        plugin.save();
        p.saveData();

        Ui.done(p);
        say(p, Component.text("Delivered " + taken + ". ", NamedTextColor.GREEN)
                .append(pay.isEmpty() ? Component.text("Nothing paid yet - your share comes when it's finished.", NamedTextColor.GRAY)
                        : Component.text("You got ", NamedTextColor.WHITE).append(Items.list(Items.lines(pay)).color(Ui.BOUNTY)))
                .append(Component.text(overflow ? " (some went to your mailbox - inventory full)" : "", NamedTextColor.GRAY)));
        Player posterOnline = Bukkit.getPlayer(poster);
        if (posterOnline != null) {
            Ui.bell(posterOnline);
            say(posterOnline, Component.text(p.getName() + " delivered " + taken + " for your bounty #" + b.id + (finished ? " - it's done! " : ". "), NamedTextColor.WHITE)
                    .append(Ui.button("Open mailbox", "/mail", Ui.MAIL)));
        }
        if (finished) announceDone(b);
        openBoard(p, 0, false);
    }

    private static List<ItemStack> concat(List<ItemStack> a, List<ItemStack> b) {
        List<ItemStack> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private static List<ItemStack> payout(Store.Bounty b, long[] counts) {
        List<ItemStack> out = new ArrayList<>();
        if (counts == null) return out;
        for (int i = 0; i < counts.length; i++) if (counts[i] > 0) out.addAll(Items.stacks(b.rewards.get(i).item(), counts[i]));
        return out;
    }

    /** Mails every contributor except `skip` their share, and the poster any refund. */
    private void payOthers(Store.Bounty b, Ledger.Shares s, String skip, String why) {
        for (Map.Entry<String, long[]> e : s.contributors.entrySet()) {
            if (e.getKey().equals(skip)) continue;
            List<ItemStack> items = payout(b, e.getValue());
            if (!items.isEmpty()) plugin.post(UUID.fromString(e.getKey()), null, "Bounty Board", why, items, 0);
        }
        List<ItemStack> refund = payout(b, s.refund);
        if (!refund.isEmpty()) {
            plugin.post(UUID.fromString(b.poster), null, "Bounty Board",
                    "Unpaid reward back from your bounty of " + Items.plainAmount(b.amount, b.wanted()), refund, 0);
        }
    }

    private void announceDone(Store.Bounty b) {
        List<String> names = new ArrayList<>();
        for (Store.Contributor c : b.contributors.values()) names.add(c.name);
        if (plugin.getConfig().getBoolean("bounty.announce", true)) {
            Component line = Component.text(b.posterName + "'s bounty for ", NamedTextColor.WHITE)
                    .append(Items.amount(b.amount, b.wanted())).append(Component.text(" is done. Delivered by " + String.join(", ", names) + ".", NamedTextColor.WHITE));
            for (Player p : Bukkit.getOnlinePlayers()) if (!p.getUniqueId().toString().equals(b.poster)) say(p, line);
        }
        if (plugin.getConfig().getBoolean("discord.bounties", true)) {
            plugin.discord().post("✅", b.posterName + "'s bounty for " + Items.plainAmount(b.amount, b.wanted()) + " is done. Delivered by " + String.join(", ", names) + ".");
        }
    }

    // ------------------------------------------------------------------ the poster's own bounty

    private void openManage(Player p, int id, boolean confirming) {
        Store.Bounty b = store().bounty(id);
        if (b == null || !b.open()) { say(p, Component.text("That bounty has closed.", NamedTextColor.YELLOW)); openBoard(p, 0, false); return; }
        Menu menu = new Menu(3, Component.text("Your bounty #" + b.id));
        ItemStack pane = Ui.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "));
        for (int i = 0; i < 27; i++) menu.set(i, pane, null);
        menu.set(4, icon(b, p), null);
        rewardRow(menu, b);

        Store.Bounty sim = store().copy(b);
        Ledger.Shares s = Ledger.settle(sim, false);
        List<Component> lore = new ArrayList<>();
        List<ItemStack> back = payout(b, s.refund);
        lore.add(Ui.plain("You get back:", NamedTextColor.GRAY));
        if (back.isEmpty()) lore.add(Ui.plain("  nothing", NamedTextColor.DARK_GRAY));
        for (Map.Entry<ItemStack, Long> e : Items.lines(back)) lore.add(Ui.plain(Component.text("  ").append(Items.amount(e.getValue(), e.getKey())), NamedTextColor.WHITE));
        if (!b.contributors.isEmpty()) lore.add(Ui.plain("People who delivered keep their share.", NamedTextColor.DARK_GRAY));
        ItemStack button = confirming
                ? Ui.glint(Ui.item(Material.RED_CONCRETE, Ui.plain("Click again to cancel it", NamedTextColor.RED), lore))
                : Ui.item(Material.BARRIER, Ui.plain("Cancel this bounty", NamedTextColor.RED), lore);
        menu.set(20, button, (pl, t) -> {
            if (!confirming) { Ui.click(pl); openManage(pl, id, true); return; }
            Store.Bounty now = store().bounty(id);
            if (now != null && now.open()) {
                close(now, Store.Bounty.CANCELLED, null);
                say(pl, Component.text("Bounty #" + id + " cancelled - the unpaid reward is in your mailbox.", NamedTextColor.YELLOW));
            }
            openBoard(pl, 0, false);
        });
        menu.set(24, Ui.item(Material.ARROW, Ui.plain("Back to the board", NamedTextColor.WHITE)), (pl, t) -> openBoard(pl, 0, false));
        menu.open(p);
    }

    /** Cancels or expires a bounty: contributors get their earned share, the poster the rest. */
    void close(Store.Bounty b, String state, String byAdmin) {
        Ledger.Shares s = Ledger.settle(b, false);
        b.state = state;
        b.closed = System.currentTimeMillis();
        String why = Store.Bounty.EXPIRED.equals(state) ? "expired" : "was cancelled";
        payOthers(b, s, null, "Your share from " + b.posterName + "'s bounty (it " + why + ")");
        plugin.save();
        Player poster = Bukkit.getPlayer(UUID.fromString(b.poster));
        if (poster != null && (byAdmin != null || Store.Bounty.EXPIRED.equals(state))) {
            say(poster, Component.text("Your bounty #" + b.id + " " + why + (byAdmin != null ? " by " + byAdmin : "") + ". The unpaid reward is in your mailbox.", NamedTextColor.YELLOW));
        }
    }

    /** Runs every minute. */
    void expire() {
        long now = System.currentTimeMillis();
        for (Store.Bounty b : store().openBounties()) if (b.expires <= now) close(b, Store.Bounty.EXPIRED, null);
    }
}
