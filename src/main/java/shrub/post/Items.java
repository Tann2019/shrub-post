package shrub.post;

import io.papermc.paper.datacomponent.DataComponentType;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemEnchantments;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.translation.GlobalTranslator;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.*;

/** Item helpers: saving items, what counts as "the same item" for a bounty, and names for chat. */
final class Items {
    private Items() { }

    /** Differences that don't make an item a different item: a name, lore, or anvil cost. */
    static final Set<DataComponentType> COSMETIC = Set.of(
            DataComponentTypes.CUSTOM_NAME, DataComponentTypes.LORE, DataComponentTypes.REPAIR_COST);

    /** Wiped from a held item before it becomes what a bounty asks for. */
    private static final List<DataComponentType> TEMPLATE_RESET = List.of(
            DataComponentTypes.CUSTOM_NAME, DataComponentTypes.LORE, DataComponentTypes.REPAIR_COST,
            DataComponentTypes.DAMAGE, DataComponentTypes.CONTAINER, DataComponentTypes.BUNDLE_CONTENTS,
            DataComponentTypes.CHARGED_PROJECTILES);

    static String encode(ItemStack it) { return Base64.getEncoder().encodeToString(it.serializeAsBytes()); }

    static ItemStack decode(String s) { return ItemStack.deserializeBytes(Base64.getDecoder().decode(s)); }

    /** What a bounty asks for: one of the item, unnamed, undamaged and empty, keeping enchantments, potion type etc. */
    static ItemStack template(ItemStack held) {
        ItemStack t = held.asOne();
        for (DataComponentType type : TEMPLATE_RESET) t.resetData(type);
        return t;
    }

    /** Would this item fill a bounty for the template? Names and lore don't matter; damage, contents and enchantments do. */
    static boolean matches(ItemStack template, ItemStack it) {
        return it != null && !it.isEmpty() && it.getType() == template.getType()
                && template.matchesWithoutData(it, COSMETIC, true);
    }

    static int count(PlayerInventory inv, ItemStack template) {
        int n = 0;
        for (ItemStack it : inv.getStorageContents()) if (matches(template, it)) n += it.getAmount();
        return n;
    }

    /** Takes up to n matching items, from the main inventory before the hotbar. Returns how many it took. */
    static int take(PlayerInventory inv, ItemStack template, int n) {
        ItemStack[] slots = inv.getStorageContents();
        int taken = 0;
        for (int pass = 0; pass < 2 && taken < n; pass++) {
            int from = pass == 0 ? slots.length - 1 : 8, to = pass == 0 ? 9 : 0;
            for (int i = from; i >= to && taken < n; i--) {
                ItemStack it = slots[i];
                if (!matches(template, it)) continue;
                int k = Math.min(it.getAmount(), n - taken);
                taken += k;
                if (k == it.getAmount()) inv.setItem(i, null);
                else { it.setAmount(it.getAmount() - k); inv.setItem(i, it); }
            }
        }
        return taken;
    }

    /** n of an item as full stacks. */
    static List<ItemStack> stacks(ItemStack template, long n) {
        List<ItemStack> out = new ArrayList<>();
        int max = Math.max(1, template.getMaxStackSize());
        while (n > 0) {
            int k = (int) Math.min(max, n);
            ItemStack s = template.clone();
            s.setAmount(k);
            out.add(s);
            n -= k;
        }
        return out;
    }

    /** Groups stacks into one entry per distinct item, with a total count. Templates have amount 1. */
    static List<Map.Entry<ItemStack, Long>> lines(Collection<ItemStack> stacks) {
        List<Map.Entry<ItemStack, Long>> out = new ArrayList<>();
        outer:
        for (ItemStack s : stacks) {
            if (s == null || s.isEmpty()) continue;
            for (Map.Entry<ItemStack, Long> e : out) {
                if (e.getKey().isSimilar(s)) { e.setValue(e.getValue() + s.getAmount()); continue outer; }
            }
            out.add(new AbstractMap.SimpleEntry<>(s.asOne(), (long) s.getAmount()));
        }
        return out;
    }

    /** Adds items to a player's inventory and returns what didn't fit. */
    static List<ItemStack> addTo(Inventory inv, Collection<ItemStack> items) {
        List<ItemStack> left = new ArrayList<>();
        for (ItemStack it : items) {
            if (it == null || it.isEmpty()) continue;
            left.addAll(inv.addItem(it.clone()).values());
        }
        return left;
    }

    /** Puts items back into a player's inventory, dropping anything that doesn't fit at their feet. */
    static void giveBack(Player p, Collection<ItemStack> items) {
        if (p.isDead()) {
            for (ItemStack it : items) if (it != null && !it.isEmpty()) p.getWorld().dropItem(p.getLocation(), it);
            return;
        }
        for (ItemStack it : addTo(p.getInventory(), items)) p.getWorld().dropItem(p.getLocation(), it);
    }

    // ------------------------------------------------------------------ names

    /** The item's name plus its enchantments, e.g. "Enchanted Book (Mending)". Rendered in the reader's language. */
    static Component describe(ItemStack it) {
        Component name = it.effectiveName();
        List<Component> enchants = new ArrayList<>();
        for (DataComponentType.Valued<ItemEnchantments> type : List.of(DataComponentTypes.ENCHANTMENTS, DataComponentTypes.STORED_ENCHANTMENTS)) {
            ItemEnchantments e = it.getData(type);
            if (e == null) continue;
            for (Map.Entry<Enchantment, Integer> en : e.enchantments().entrySet()) enchants.add(en.getKey().displayName(en.getValue()));
        }
        if (enchants.isEmpty()) return name;
        return name.append(Component.text(" (")).append(Component.join(JoinConfiguration.commas(true), enchants)).append(Component.text(")"));
    }

    static Component amount(long n, ItemStack it) { return Component.text(n + " × ").append(describe(it)); }

    /** English plain text, for Discord and the console. */
    static String plain(Component c) { return PlainTextComponentSerializer.plainText().serialize(GlobalTranslator.render(c, Locale.US)); }

    static String plainAmount(long n, ItemStack it) { return plain(amount(n, it)); }

    /** "5 × Diamond, 1 × Diamond Sword (Sharpness V)" */
    static Component list(List<Map.Entry<ItemStack, Long>> lines) {
        List<Component> parts = new ArrayList<>();
        for (Map.Entry<ItemStack, Long> e : lines) parts.add(amount(e.getValue(), e.getKey()));
        return parts.isEmpty() ? Component.text("nothing") : Component.join(JoinConfiguration.commas(true), parts);
    }

    static Material material(String id) {
        Material m = Material.matchMaterial(id);
        return m != null && m.isItem() && !m.isAir() ? m : null;
    }
}
