package shrub.post;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/** /mail: letters and parcels between players, and the mailbox menu. */
final class Mailroom {
    private static final int PAGE = 45;

    private final ShrubPost plugin;
    private final Map<UUID, Long> lastSent = new HashMap<>();

    Mailroom(ShrubPost plugin) { this.plugin = plugin; }

    private void say(CommandSender to, Component msg) { to.sendMessage(Component.text("✉ ", Ui.MAIL).append(msg)); }

    // ------------------------------------------------------------------ commands

    void command(CommandSender s, String[] args) {
        String sub = args.length == 0 ? "open" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "open", "box", "inbox" -> {
                if (s instanceof Player p) openMailbox(p, 0);
                else s.sendMessage("Players only. Console can use /mail send <player> <message>.");
            }
            case "send", "letter" -> {
                if (args.length < 3) { say(s, Component.text("/mail send <player> <message>", NamedTextColor.GRAY)); return; }
                sendLetter(s, args[1], String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
            }
            case "parcel" -> {
                if (!(s instanceof Player p)) { s.sendMessage("Players only."); return; }
                if (args.length < 2) { say(p, Component.text("/mail parcel <player> [note]", NamedTextColor.GRAY)); return; }
                startParcel(p, args[1], args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : "");
            }
            case "read" -> {
                if (s instanceof Player p) readAll(p);
            }
            default -> help(s);
        }
    }

    private void help(CommandSender s) {
        s.sendMessage(Component.text("Mail", Ui.MAIL).append(Component.text(" - letters and parcels, even when they're offline", NamedTextColor.GRAY)));
        s.sendMessage(Component.text(" /mail", NamedTextColor.WHITE).append(Component.text("  open your mailbox", NamedTextColor.GRAY)));
        s.sendMessage(Component.text(" /mail send <player> <message>", NamedTextColor.WHITE).append(Component.text("  send a letter", NamedTextColor.GRAY)));
        s.sendMessage(Component.text(" /mail parcel <player> [note]", NamedTextColor.WHITE).append(Component.text("  send items", NamedTextColor.GRAY)));
        s.sendMessage(Component.text(" /mail read", NamedTextColor.WHITE).append(Component.text("  show unread letters here in chat", NamedTextColor.GRAY)));
    }

    List<String> complete(CommandSender s, String[] args) {
        if (args.length == 1) {
            List<String> opts = new ArrayList<>(List.of("send", "parcel", "read"));
            opts.removeIf(o -> !o.startsWith(args[0].toLowerCase(Locale.ROOT)));
            return opts;
        }
        if (args.length == 2 && List.of("send", "letter", "parcel").contains(args[0].toLowerCase(Locale.ROOT))) {
            return ShrubPost.playerNames(args[1]);
        }
        return List.of();
    }

    /** Who a letter or parcel can go to, or null after telling the sender why not. */
    private OfflinePlayer recipient(CommandSender s, String name) {
        OfflinePlayer to = ShrubPost.findPlayer(name);
        if (to == null) {
            say(s, Component.text("Nobody called " + name + " has played here.", NamedTextColor.RED));
            return null;
        }
        if (s instanceof Player p && p.getUniqueId().equals(to.getUniqueId())) {
            say(s, Component.text("You can't send mail to yourself.", NamedTextColor.RED));
            return null;
        }
        return to;
    }

    /** False (after saying so) if this player sent something a moment ago. */
    private boolean cooledDown(CommandSender s) {
        if (!(s instanceof Player p)) return true;
        long wait = plugin.getConfig().getLong("mail.send-cooldown-seconds", 3) * 1000;
        Long last = lastSent.get(p.getUniqueId());
        if (last != null && System.currentTimeMillis() - last < wait) {
            say(p, Component.text("Slow down a moment before sending more mail.", NamedTextColor.RED));
            return false;
        }
        return true;
    }

    private void sendLetter(CommandSender s, String toName, String raw) {
        OfflinePlayer to = recipient(s, toName);
        if (to == null || !cooledDown(s)) return;
        String text = Ui.clean(raw);
        int max = plugin.getConfig().getInt("mail.max-letter-length", 240);
        if (text.isEmpty()) { say(s, Component.text("Write something!", NamedTextColor.RED)); return; }
        if (text.length() > max) { say(s, Component.text("That's too long - keep letters under " + max + " characters.", NamedTextColor.RED)); return; }
        UUID from = s instanceof Player p ? p.getUniqueId() : null;
        if (from != null && plugin.store().count(to.getUniqueId(), from.toString(), false) >= plugin.getConfig().getInt("mail.max-unread-per-sender", 20)) {
            say(s, Component.text(to.getName() + " hasn't read your last letters yet - their mailbox is full of them.", NamedTextColor.RED));
            return;
        }
        if (from != null) lastSent.put(from, System.currentTimeMillis());
        plugin.post(to.getUniqueId(), from, s instanceof Player p ? p.getName() : "Server", text, List.of(), 0);
        say(s, Component.text("Letter sent to " + to.getName() + (to.isOnline() ? "." : ". They'll see it when they log in."), NamedTextColor.GREEN));
    }

    private void startParcel(Player p, String toName, String rawNote) {
        OfflinePlayer to = recipient(p, toName);
        if (to == null) return;
        String note = Ui.clean(rawNote);
        int max = plugin.getConfig().getInt("mail.max-letter-length", 240);
        if (note.length() > max) { say(p, Component.text("That note is too long - keep it under " + max + " characters.", NamedTextColor.RED)); return; }
        String name = to.getName();
        List<Component> infoLore = new ArrayList<>();
        infoLore.add(Ui.plain("Click items in your inventory to pack them", NamedTextColor.GRAY));
        infoLore.add(Ui.plain("(right-click packs just one).", NamedTextColor.GRAY));
        infoLore.add(Ui.plain("Click a packed item to take it back.", NamedTextColor.GRAY));
        if (!note.isEmpty()) {
            infoLore.add(Component.empty());
            for (String line : Ui.wrap("Note: " + note, 34, 4)) infoLore.add(Ui.plain(line, NamedTextColor.WHITE));
        }
        ItemStack info = Ui.item(Material.PAPER, Ui.plain("Parcel for " + name, Ui.MAIL), infoLore);
        ItemStack send = Ui.item(Material.LIME_CONCRETE, Ui.plain("Send parcel to " + name, NamedTextColor.GREEN),
                "It waits in their mailbox until they collect it.");
        new Staging(Component.text("Parcel for " + name), info, send, (pl, items) -> {
            if (items.isEmpty()) { pl.sendActionBar(Component.text("Pack something first.", NamedTextColor.RED)); return false; }
            if (!cooledDown(pl)) return false;
            if (plugin.store().count(to.getUniqueId(), pl.getUniqueId().toString(), true) >= plugin.getConfig().getInt("mail.max-parcels-per-sender", 10)) {
                say(pl, Component.text(name + " has too many of your parcels waiting already.", NamedTextColor.RED));
                return false;
            }
            lastSent.put(pl.getUniqueId(), System.currentTimeMillis());
            plugin.post(to.getUniqueId(), pl.getUniqueId(), pl.getName(), note, items, 0);
            pl.saveData();
            Ui.done(pl);
            say(pl, Component.text("Parcel sent to " + name + ": ", NamedTextColor.GREEN).append(Items.list(Items.lines(items)).color(NamedTextColor.WHITE)));
            return true;
        }).open(p);
    }

    // ------------------------------------------------------------------ telling people

    /** A new letter or parcel arrived: tell the recipient if they're online. */
    void announce(UUID to, Store.Mail m) {
        Player p = Bukkit.getPlayer(to);
        if (p == null) return;
        Ui.bell(p);
        if (m.parcel()) {
            say(p, Component.text("Parcel from " + m.fromName + " ", NamedTextColor.WHITE).append(Ui.button("Open mailbox", "/mail", Ui.MAIL)));
        } else {
            say(p, Component.text("Letter from " + m.fromName + ": ", NamedTextColor.WHITE)
                    .append(Component.text(preview(m.text), NamedTextColor.GRAY)).append(Component.text(" "))
                    .append(Ui.button("Read", "/mail read", Ui.MAIL)));
        }
    }

    private static String preview(String text) { return text.length() > 40 ? text.substring(0, 39) + "…" : text; }

    /** On join: what's waiting. */
    void greet(Player p) {
        long letters = 0, parcels = 0;
        for (Store.Mail m : plugin.store().mailFor(p.getUniqueId())) {
            if (m.parcel()) parcels++;
            else if (!m.read) letters++;
        }
        if (letters == 0 && parcels == 0) return;
        List<String> parts = new ArrayList<>();
        if (letters > 0) parts.add(Ui.plural(letters, "unread letter", "unread letters"));
        if (parcels > 0) parts.add(Ui.plural(parcels, "parcel", "parcels"));
        Ui.bell(p);
        say(p, Component.text("You have " + String.join(" and ", parts) + " waiting. ", NamedTextColor.WHITE)
                .append(Ui.button("Open mailbox", "/mail", Ui.MAIL)));
    }

    private void readAll(Player p) {
        List<Store.Mail> unread = new ArrayList<>();
        for (Store.Mail m : plugin.store().mailFor(p.getUniqueId())) if (!m.parcel() && !m.read) unread.add(m);
        if (unread.isEmpty()) {
            say(p, Component.text("No unread letters. ", NamedTextColor.GRAY).append(Ui.button("Open mailbox", "/mail", Ui.MAIL)));
            return;
        }
        Collections.reverse(unread);            // oldest first, like a conversation
        for (Store.Mail m : unread) show(p, m);
        plugin.save();
    }

    /** Prints a letter in chat and marks it read (the caller saves). */
    private void show(Player p, Store.Mail m) {
        m.read = true;
        p.sendMessage(Component.text("✉ ", Ui.MAIL).append(Component.text("Letter from " + m.fromName, Ui.MAIL))
                .append(Component.text(" · " + Ui.ago(m.sent), NamedTextColor.DARK_GRAY)));
        p.sendMessage(Component.text("  " + m.text, NamedTextColor.WHITE));
        if (m.from != null) p.sendMessage(Component.text("  ").append(Ui.suggest("Reply", "/mail send " + m.fromName + " ", Ui.MAIL)));
    }

    // ------------------------------------------------------------------ the mailbox

    void openMailbox(Player p, int page) {
        Menu menu = new Menu(6, Component.text("Mailbox"));
        render(menu, p, page);
        menu.open(p);
    }

    private void render(Menu menu, Player p, int page) {
        menu.clear();
        List<Store.Mail> all = plugin.store().mailFor(p.getUniqueId());
        int pages = Math.max(1, (all.size() + PAGE - 1) / PAGE);
        int pg = Math.min(page, pages - 1);
        for (int i = 0; i < PAGE && pg * PAGE + i < all.size(); i++) {
            Store.Mail m = all.get(pg * PAGE + i);
            menu.set(i, icon(m), (pl, t) -> {
                if (m.parcel()) collect(pl, m);
                else if (t.isShiftClick()) { plugin.store().remove(m); plugin.save(); Ui.click(pl); }
                else { show(pl, m); plugin.save(); Ui.click(pl); }
                render(menu, pl, pg);
            });
        }
        ItemStack pane = Ui.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "));
        for (int i = PAGE; i < 54; i++) menu.set(i, pane, null);
        if (pg > 0) menu.set(45, Ui.item(Material.ARROW, Ui.plain("Previous page", NamedTextColor.WHITE)), (pl, t) -> render(menu, pl, pg - 1));
        if (pg < pages - 1) menu.set(53, Ui.item(Material.ARROW, Ui.plain("Next page", NamedTextColor.WHITE)), (pl, t) -> render(menu, pl, pg + 1));
        long parcels = all.stream().filter(Store.Mail::parcel).count();
        long read = all.stream().filter(m -> !m.parcel() && m.read).count();
        if (parcels > 0) {
            menu.set(47, Ui.item(Material.HOPPER, Ui.plain("Collect all parcels", NamedTextColor.GREEN), "As much as fits in your inventory."),
                    (pl, t) -> { collectAll(pl); render(menu, pl, pg); });
        }
        menu.set(49, Ui.item(Material.WRITABLE_BOOK, Ui.plain("Sending mail", Ui.MAIL),
                "/mail send <player> <message>", "/mail parcel <player> [note]", "", "Click a letter to read it in chat,", "shift-click to delete it."), null);
        if (read > 0) {
            menu.set(51, Ui.item(Material.LAVA_BUCKET, Ui.plain("Delete " + Ui.plural(read, "read letter", "read letters"), NamedTextColor.RED), "Parcels are never deleted."),
                    (pl, t) -> {
                        for (Store.Mail m : plugin.store().mailFor(pl.getUniqueId())) if (!m.parcel() && m.read) plugin.store().remove(m);
                        plugin.save();
                        Ui.click(pl);
                        render(menu, pl, 0);
                    });
        }
        menu.set(52, Ui.item(Material.OAK_HANGING_SIGN, Ui.plain("Bounty board", Ui.BOUNTY)), (pl, t) -> plugin.board().openBoard(pl, 0, false));
    }

    private ItemStack icon(Store.Mail m) {
        List<Component> lore = new ArrayList<>();
        lore.add(Ui.plain(Ui.ago(m.sent), NamedTextColor.DARK_GRAY));
        if (m.parcel()) {
            if (!m.text.isEmpty()) for (String line : Ui.wrap(m.text, 34, 4)) lore.add(Ui.plain(line, NamedTextColor.WHITE));
            List<Map.Entry<ItemStack, Long>> lines = Items.lines(m.stacks());
            for (int i = 0; i < lines.size() && i < 8; i++) lore.add(Ui.plain(Items.amount(lines.get(i).getValue(), lines.get(i).getKey()), NamedTextColor.GRAY));
            if (lines.size() > 8) lore.add(Ui.plain("…and " + (lines.size() - 8) + " more", NamedTextColor.GRAY));
            lore.add(Component.empty());
            lore.add(Ui.plain("Click to collect", NamedTextColor.GREEN));
            return Ui.item(Material.CHEST, Ui.plain("Parcel from " + m.fromName, Ui.MAIL), lore);
        }
        for (String line : Ui.wrap(m.text, 34, 6)) lore.add(Ui.plain(line, NamedTextColor.WHITE));
        lore.add(Component.empty());
        lore.add(Ui.plain(m.read ? "Click to read again · shift-click to delete" : "Click to read · shift-click to delete", NamedTextColor.GREEN));
        ItemStack it = Ui.item(Material.PAPER, Ui.plain((m.read ? "Letter from " : "New letter from ") + m.fromName, m.read ? NamedTextColor.GRAY : Ui.MAIL), lore);
        return m.read ? it : Ui.glint(it);
    }

    /** Moves a parcel into the player's inventory; anything that doesn't fit stays in the parcel. */
    private boolean collect(Player p, Store.Mail m) {
        if (plugin.store().mail(m.id) == null) return false;           // already collected
        List<ItemStack> stacks = m.stacks();
        List<ItemStack> left = Items.addTo(p.getInventory(), stacks);
        long before = stacks.stream().mapToLong(ItemStack::getAmount).sum();
        long after = left.stream().mapToLong(ItemStack::getAmount).sum();
        if (after == before) {
            Ui.deny(p);
            p.sendActionBar(Component.text("Your inventory is full.", NamedTextColor.RED));
            return false;
        }
        if (left.isEmpty()) plugin.store().remove(m);
        else m.setStacks(left);
        plugin.save();
        p.saveData();
        Ui.done(p);
        if (!m.text.isEmpty()) say(p, Component.text("Parcel from " + m.fromName + ": ", Ui.MAIL).append(Component.text(m.text, NamedTextColor.WHITE)));
        if (!left.isEmpty()) p.sendActionBar(Component.text("Your inventory filled up - the rest is still in the parcel.", NamedTextColor.YELLOW));
        return true;
    }

    private void collectAll(Player p) {
        for (Store.Mail m : plugin.store().mailFor(p.getUniqueId())) {
            if (m.parcel() && !collect(p, m)) break;
        }
    }
}
