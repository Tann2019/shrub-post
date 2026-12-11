package shrub.post;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

final class Ui {
    private Ui() { }

    static final TextColor MAIL = TextColor.color(0x7FB3E0);
    static final TextColor BOUNTY = TextColor.color(0xE0B04A);

    static Component plain(String text, TextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    static Component plain(Component c, TextColor color) {
        return c.colorIfAbsent(color).decoration(TextDecoration.ITALIC, false);
    }

    static ItemStack item(Material m, Component name, List<Component> lore) {
        return relabel(new ItemStack(m), name, lore);
    }

    static ItemStack item(Material m, Component name, String... lore) {
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(plain(s, NamedTextColor.GRAY));
        return item(m, name, l);
    }

    /** A copy of a real item with our own name and lore; its enchantments etc. still show. */
    static ItemStack relabel(ItemStack base, Component name, List<Component> lore) {
        ItemStack it = base.clone();
        ItemMeta meta = it.getItemMeta();
        meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        it.setItemMeta(meta);
        return it;
    }

    static ItemStack glint(ItemStack it) {
        ItemMeta meta = it.getItemMeta();
        meta.setEnchantmentGlintOverride(true);
        it.setItemMeta(meta);
        return it;
    }

    static Component button(String label, String command, TextColor color) {
        return Component.text("[" + label + "]", color)
                .clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(Component.text(command, NamedTextColor.GRAY)));
    }

    static Component suggest(String label, String command, TextColor color) {
        return Component.text("[" + label + "]", color)
                .clickEvent(ClickEvent.suggestCommand(command))
                .hoverEvent(HoverEvent.showText(Component.text("Click to type " + command, NamedTextColor.GRAY)));
    }

    static void click(Player p) { p.playSound(p, Sound.UI_BUTTON_CLICK, 0.4f, 1.2f); }

    static void done(Player p) { p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.1f); }

    static void deny(Player p) { p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.7f); }

    static void bell(Player p) { p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BELL, 0.7f, 1.4f); }

    // ------------------------------------------------------------------ text

    /** "5m", "3h", "2d" */
    static String span(long millis) {
        long m = Math.max(0, millis) / 60000;
        if (m < 1) return "<1m";
        if (m < 60) return m + "m";
        long h = m / 60;
        if (h < 48) return h + "h";
        return (h / 24) + "d";
    }

    static String ago(long when) {
        long d = System.currentTimeMillis() - when;
        return d < 60000 ? "just now" : span(d) + " ago";
    }

    /** Splits text into lines of at most `width` characters, at spaces where possible. */
    static List<String> wrap(String text, int width, int maxLines) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            while (word.length() > width) {               // a very long word: hard-split it
                if (!line.isEmpty()) { out.add(line.toString()); line.setLength(0); }
                out.add(word.substring(0, width));
                word = word.substring(width);
            }
            if (line.length() + word.length() + (line.isEmpty() ? 0 : 1) > width) {
                out.add(line.toString());
                line.setLength(0);
            }
            if (!line.isEmpty()) line.append(' ');
            line.append(word);
        }
        if (!line.isEmpty()) out.add(line.toString());
        if (out.size() > maxLines) {
            out = new ArrayList<>(out.subList(0, maxLines));
            out.set(maxLines - 1, out.get(maxLines - 1) + "…");
        }
        return out;
    }

    /** Text a player typed, made safe to show: no formatting codes or control characters. */
    static String clean(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) if (c != '§' && c >= 0x20) b.append(c);
        return b.toString().trim();
    }

    static String plural(long n, String one, String many) { return n + " " + (n == 1 ? one : many); }
}
