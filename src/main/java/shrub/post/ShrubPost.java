package shrub.post;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

/**
 * Offline mail, parcels and a bounty board. Other plugins (ShrubGoals) send items through
 * {@link #sendParcel}, so rewards reach players who are offline or have a full inventory.
 */
public final class ShrubPost extends JavaPlugin implements Listener {
    private static ShrubPost instance;

    private static final Set<ClickType> CLICKS = EnumSet.of(ClickType.LEFT, ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT);

    private Store store;
    private Mailroom mailroom;
    private Board board;
    private Discord discord;

    public static ShrubPost get() { return instance; }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onEnable() {
        saveDefaultConfig();
        store = new Store(new File(getDataFolder(), "post.json"));
        try {
            store.load();
        } catch (Exception e) {
            // post.json holds players' items: never start empty over it
            getLogger().severe("Couldn't read post.json, so ShrubPost is NOT running (the file is untouched): " + e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        instance = this;
        discord = new Discord(this);
        mailroom = new Mailroom(this);
        board = new Board(this);
        getServer().getPluginManager().registerEvents(this, this);
        prune();
        Bukkit.getScheduler().runTaskTimer(this, board::expire, 200L, 1200L);
        Bukkit.getScheduler().runTaskTimer(this, this::prune, 72000L, 72000L);
        getLogger().info("ShrubPost ready: " + store.openBounties().size() + " open bounties.");
    }

    @Override
    public void onDisable() {
        // hand back anything sitting in a half-made parcel or reward
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menu m) {
                m.closed(p);
                p.closeInventory();
            }
        }
        if (instance == this) {
            save();
            instance = null;
        }
    }

    Store store() { return store; }
    Mailroom mailroom() { return mailroom; }
    Board board() { return board; }
    Discord discord() { return discord; }

    /** Writes post.json. Called right after every change that moves items. */
    void save() {
        try {
            store.save();
        } catch (Exception e) {
            getLogger().severe("Couldn't save post.json: " + e);
        }
    }

    private void prune() {
        long days = getConfig().getLong("mail.delete-read-after-days", 60);
        if (store.prune(System.currentTimeMillis() - days * 24 * 3600 * 1000)) save();
    }

    // ------------------------------------------------------------------ API

    /**
     * Puts a parcel (or a letter, if there are no items) in a player's mailbox and tells them
     * if they're online. Used by ShrubGoals; the items now belong to the mailbox.
     */
    public void sendParcel(UUID to, String fromName, String note, List<ItemStack> items) {
        post(to, null, fromName, note, items, 0);
    }

    Store.Mail post(UUID to, UUID from, String fromName, String text, List<ItemStack> items, int bounty) {
        return post(to, from, fromName, text, items, bounty, true);
    }

    /** announce = false when the caller tells the recipient itself. */
    Store.Mail post(UUID to, UUID from, String fromName, String text, List<ItemStack> items, int bounty, boolean announce) {
        Store.Mail m = new Store.Mail();
        m.id = store.nextId();
        m.to = to.toString();
        m.from = from == null ? null : from.toString();
        m.fromName = fromName;
        m.sent = System.currentTimeMillis();
        m.text = text == null ? "" : text;
        m.setStacks(items);
        m.bounty = bounty;
        store.add(m);
        save();
        if (announce) mailroom.announce(to, m);
        return m;
    }

    /**
     * Gives items to an online player; whatever doesn't fit goes to their mailbox.
     * Returns true if something went to the mailbox.
     */
    boolean give(Player p, List<ItemStack> items, String why) {
        List<ItemStack> left = Items.addTo(p.getInventory(), items);
        if (left.isEmpty()) return false;
        post(p.getUniqueId(), null, "Post Office", "Didn't fit in your inventory: " + why, left, 0);
        return true;
    }

    /** Players by name, online first, then anyone who has played here before. */
    static OfflinePlayer findPlayer(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        OfflinePlayer op = Bukkit.getServer().getOfflinePlayerIfCached(name);
        return op != null && op.hasPlayedBefore() ? op : null;
    }

    static List<String> playerNames(String prefix) {
        List<String> out = new ArrayList<>();
        String p = prefix.toLowerCase(Locale.ROOT);
        for (OfflinePlayer op : Bukkit.getOfflinePlayers()) {
            String n = op.getName();
            if (n != null && n.toLowerCase(Locale.ROOT).startsWith(p)) out.add(n);
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    void say(CommandSender to, Component msg) { to.sendMessage(msg); }

    // ------------------------------------------------------------------ events

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) mailroom.greet(p); }, 60L);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() == null || !CLICKS.contains(e.getClick())) return;
        boolean inTop = e.getClickedInventory() == top;
        int slot = e.getSlot();
        ClickType type = e.getClick();
        if (inTop && !m.debounce()) return;
        // act next tick (opening and closing inventories inside a click event is unsafe), and only
        // if this menu is still the one open - otherwise a late click could act on a closed parcel
        Bukkit.getScheduler().runTask(this, () -> {
            if (p.getOpenInventory().getTopInventory().getHolder() != m) return;
            if (inTop) m.click(p, slot, type);
            else m.clickOwn(p, slot, type);
        });
    }

    @EventHandler
    public void onMenuDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler
    public void onMenuClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof Menu m && e.getPlayer() instanceof Player p) m.closed(p);
    }

    // ------------------------------------------------------------------ commands

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equals("mail")) mailroom.command(sender, args);
        else board.command(sender, args);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        return cmd.getName().equals("mail") ? mailroom.complete(sender, args) : board.complete(sender, args);
    }

    boolean noPerm(CommandSender s) {
        s.sendMessage(Component.text("That's for admins.", NamedTextColor.RED));
        return true;
    }
}
