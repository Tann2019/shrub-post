package shrub.post;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A chest menu. Every click is cancelled and nothing is ever moved by the client:
 * slots run actions, and clicks in the player's own inventory can be handled too
 * (that's how items are added to a parcel or a reward). Closing runs onClose once.
 */
final class Menu implements InventoryHolder {
    interface Click { void run(Player p, ClickType type); }
    interface OwnClick { void run(Player p, int slot, ClickType type); }

    private final Inventory inventory;
    private final Map<Integer, Click> actions = new HashMap<>();
    private OwnClick own;
    private Consumer<Player> onClose;
    private long lastClick;

    Menu(int rows, Component title) {
        this.inventory = Bukkit.createInventory(this, rows * 9, title);
    }

    Menu set(int slot, ItemStack item, Click action) {
        inventory.setItem(slot, item);
        if (action != null) actions.put(slot, action);
        else actions.remove(slot);
        return this;
    }

    Menu clear() {
        inventory.clear();
        actions.clear();
        return this;
    }

    Menu onOwnClick(OwnClick c) { own = c; return this; }

    Menu onClose(Consumer<Player> c) { onClose = c; return this; }

    int size() { return inventory.getSize(); }

    /**
     * False for a second button click within 200 ms. Menus redraw in place after an action, so
     * a fast double click could otherwise hit whatever moved into that slot.
     */
    boolean debounce() {
        long now = System.currentTimeMillis();
        if (now - lastClick < 200) return false;
        lastClick = now;
        return true;
    }

    void click(Player p, int slot, ClickType type) {
        Click a = actions.get(slot);
        if (a != null) a.run(p, type);
    }

    void clickOwn(Player p, int slot, ClickType type) {
        if (own != null) own.run(p, slot, type);
    }

    void closed(Player p) {
        Consumer<Player> c = onClose;
        onClose = null;
        if (c != null) c.accept(p);
    }

    void open(Player p) { p.openInventory(inventory); }

    @Override
    public Inventory getInventory() { return inventory; }
}
