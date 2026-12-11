package shrub.post;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Packing a parcel or a bounty reward: click items in your inventory to put them in (right-click
 * puts one), click them in the top rows to take them back. Unless confirmed, everything goes
 * back to the player when the menu closes - including on logout or a server stop.
 */
final class Staging {
    /** Takes the packed items if it accepts them; returns false (and says why) to keep the menu open. */
    interface Confirm { boolean accept(Player p, List<ItemStack> items); }

    private static final int SLOTS = 18;

    private final Menu menu;
    private final Inventory held = Bukkit.createInventory(null, SLOTS);
    private final ItemStack info, confirm;
    private final Confirm onConfirm;
    private boolean committed;

    Staging(Component title, ItemStack info, ItemStack confirm, Confirm onConfirm) {
        this.menu = new Menu(3, title);
        this.info = info;
        this.confirm = confirm;
        this.onConfirm = onConfirm;
        menu.onOwnClick(this::put).onClose(this::closed);
    }

    void open(Player p) {
        render();
        menu.open(p);
    }

    private void render() {
        menu.clear();
        for (int i = 0; i < SLOTS; i++) {
            ItemStack it = held.getItem(i);
            final int slot = i;
            if (it != null) menu.set(i, it.clone(), (p, t) -> takeBack(p, slot));
        }
        ItemStack pane = Ui.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "));
        for (int i = SLOTS; i < 27; i++) menu.set(i, pane, null);
        menu.set(18, info, null);
        menu.set(22, confirm, (p, t) -> confirm(p));
        menu.set(26, Ui.item(Material.BARRIER, Ui.plain("Cancel", NamedTextColor.RED), "Everything goes back to your inventory."),
                (p, t) -> p.closeInventory());
    }

    private void put(Player p, int slot, ClickType type) {
        ItemStack it = p.getInventory().getItem(slot);
        if (it == null || it.isEmpty()) return;
        int n = type.isRightClick() ? 1 : it.getAmount();
        ItemStack moving = it.clone();
        moving.setAmount(n);
        int left = 0;
        for (ItemStack l : held.addItem(moving).values()) left += l.getAmount();
        int moved = n - left;
        if (moved == 0) {
            Ui.deny(p);
            p.sendActionBar(Component.text("That's full - take something out first.", NamedTextColor.RED));
            return;
        }
        if (moved == it.getAmount()) p.getInventory().setItem(slot, null);
        else { it.setAmount(it.getAmount() - moved); p.getInventory().setItem(slot, it); }
        Ui.click(p);
        render();
    }

    private void takeBack(Player p, int slot) {
        ItemStack it = held.getItem(slot);
        if (it == null) return;
        List<ItemStack> left = Items.addTo(p.getInventory(), List.of(it));
        held.setItem(slot, left.isEmpty() ? null : left.get(0));
        if (!left.isEmpty()) p.sendActionBar(Component.text("Your inventory is full.", NamedTextColor.RED));
        Ui.click(p);
        render();
    }

    private void confirm(Player p) {
        if (committed) return;
        List<ItemStack> items = contents();
        if (!onConfirm.accept(p, items)) {
            Ui.deny(p);
            return;
        }
        committed = true;
        held.clear();
        p.closeInventory();
    }

    private void closed(Player p) {
        if (committed) return;
        committed = true;
        List<ItemStack> items = contents();
        held.clear();
        if (!items.isEmpty()) Items.giveBack(p, items);
    }

    private List<ItemStack> contents() {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack it : held.getContents()) if (it != null && !it.isEmpty()) out.add(it.clone());
        return out;
    }

}
