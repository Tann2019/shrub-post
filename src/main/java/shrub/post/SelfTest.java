package shrub.post;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemEnchantments;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.util.*;

/**
 * /bounty selftest - checks the payout maths, item matching and saving without touching
 * real mail or bounties. Safe on the live server: it only uses a temporary file.
 */
final class SelfTest {
    private final ShrubPost plugin;
    private CommandSender out;
    private int pass, fail;

    SelfTest(ShrubPost plugin) { this.plugin = plugin; }

    private void check(String what, boolean ok, String detail) {
        if (ok) pass++; else fail++;
        out.sendMessage((ok ? "PASS " : "FAIL ") + what + (detail == null ? "" : "  (" + detail + ")"));
    }

    void run(CommandSender sender) {
        out = sender;
        try {
            payouts();
            conservation();
            matching();
            saving();
            check("3s of an item that stacks to 16 is 48", Board.parseAmount("3s", 16) == 48, null);
            check("130 diamonds are 64 + 64 + 2", Items.stacks(new ItemStack(Material.DIAMOND), 130).stream().map(ItemStack::getAmount).toList().equals(List.of(64, 64, 2)), null);
            check("wrap keeps lines short", Ui.wrap("the quick brown fox jumps over the lazy dog again and again", 12, 10).stream().allMatch(l -> l.length() <= 12), null);
        } catch (Exception e) {
            fail++;
            out.sendMessage("FAIL exception: " + e);
            e.printStackTrace();
        } finally {
            out.sendMessage("SELFTEST DONE: " + pass + " passed, " + fail + " failed");
        }
    }

    private static Store.Bounty bounty(long amount, long... rewards) {
        Store.Bounty b = new Store.Bounty();
        b.amount = amount;
        b.poster = UUID.randomUUID().toString();
        for (long r : rewards) {
            Store.Reward x = new Store.Reward();
            x.total = x.left = r;
            b.rewards.add(x);
        }
        return b;
    }

    private static long got(Ledger.Shares s, String who, int line) {
        long[] a = s.contributors.get(who);
        return a == null ? 0 : a[line];
    }

    private void payouts() {
        // two halves of 64 for 5 diamonds: 2 now, the last 3 at the end
        Store.Bounty b = bounty(64, 5);
        Ledger.Shares s1 = Ledger.deliver(b, "A", "A", 32);
        check("half the bounty pays floor(5/2) = 2", got(s1, "A", 0) == 2, String.valueOf(got(s1, "A", 0)));
        Ledger.Shares s2 = Ledger.deliver(b, "B", "B", 40);
        check("delivering more than needed only takes what's needed", b.delivered == 64, String.valueOf(b.delivered));
        check("finishing hands out the rest (3)", got(s2, "B", 0) + got(s2, "A", 0) == 3 && b.rewards.get(0).left == 0,
                "B " + got(s2, "B", 0) + ", A " + got(s2, "A", 0));

        // a single sword: 63 vs 1 - the big contributor gets it, not the last one
        b = bounty(64, 1);
        Ledger.deliver(b, "big", "big", 63);
        Ledger.Shares s = Ledger.deliver(b, "small", "small", 1);
        check("the one sword goes to whoever delivered most", got(s, "big", 0) == 1 && got(s, "small", 0) == 0, null);

        // cancelled: 33 of 64 delivered of a 1-item reward rounds to the contributor, 31 rounds back to the poster
        b = bounty(64, 1);
        Ledger.deliver(b, "A", "A", 33);
        s = Ledger.settle(b, false);
        check("cancel after 33/64: the contributor gets the item", got(s, "A", 0) == 1 && s.refund[0] == 0, null);
        b = bounty(64, 1);
        Ledger.deliver(b, "A", "A", 31);
        s = Ledger.settle(b, false);
        check("cancel after 31/64: the poster gets it back", got(s, "A", 0) == 0 && s.refund[0] == 1, null);

        // nobody delivered: everything back
        b = bounty(10, 7, 3);
        s = Ledger.settle(b, false);
        check("cancel with no deliveries refunds everything", s.refund[0] == 7 && s.refund[1] == 3, null);
    }

    /** Random bounties and deliveries: paid + refunded must always equal the reward. */
    private void conservation() {
        Random rnd = new Random(42);
        int bad = 0;
        String detail = null;
        for (int t = 0; t < 2000; t++) {
            long amount = 1 + rnd.nextInt(500);
            int lines = 1 + rnd.nextInt(3);
            long[] rewards = new long[lines];
            for (int i = 0; i < lines; i++) rewards[i] = 1 + rnd.nextInt(200);
            Store.Bounty b = bounty(amount, rewards);
            long[] given = new long[lines];
            int people = 1 + rnd.nextInt(5);
            boolean cancel = rnd.nextInt(3) == 0;
            while (b.delivered < b.amount) {
                if (cancel && rnd.nextInt(4) == 0) break;
                String who = "p" + rnd.nextInt(people);
                Ledger.Shares s = Ledger.deliver(b, who, who, 1 + rnd.nextInt((int) Math.min(100, amount)));
                for (long[] a : s.contributors.values()) for (int i = 0; i < lines; i++) given[i] += a[i];
                if (s.refund != null) for (int i = 0; i < lines; i++) given[i] += s.refund[i];
            }
            if (b.delivered < b.amount) {
                Ledger.Shares s = Ledger.settle(b, false);
                for (long[] a : s.contributors.values()) for (int i = 0; i < lines; i++) given[i] += a[i];
                for (int i = 0; i < lines; i++) given[i] += s.refund[i];
            }
            for (int i = 0; i < lines; i++) {
                if (given[i] != rewards[i] || b.rewards.get(i).left != 0) {
                    bad++;
                    detail = "case " + t + " line " + i + ": " + given[i] + " of " + rewards[i];
                }
            }
        }
        check("2000 random bounties never create or lose an item", bad == 0, detail);
    }

    private void matching() {
        ItemStack copper = ItemStack.of(Material.COPPER_INGOT);
        ItemStack named = ItemStack.of(Material.COPPER_INGOT, 5);
        named.setData(DataComponentTypes.CUSTOM_NAME, Component.text("Shiny"));
        check("a renamed item still counts", Items.matches(copper, named), null);
        check("a different item doesn't", !Items.matches(copper, ItemStack.of(Material.IRON_INGOT)), null);

        ItemStack sword = ItemStack.of(Material.DIAMOND_SWORD);
        ItemStack worn = sword.clone();
        worn.setData(DataComponentTypes.DAMAGE, 300);
        check("a damaged sword doesn't fill a bounty for a sword", !Items.matches(sword, worn), null);
        check("a bounty posted from a worn sword asks for an undamaged one", Items.matches(Items.template(worn), sword), null);

        ItemStack mending = ItemStack.of(Material.ENCHANTED_BOOK);
        mending.setData(DataComponentTypes.STORED_ENCHANTMENTS, ItemEnchantments.itemEnchantments().add(Enchantment.MENDING, 1).build());
        ItemStack unbreaking = ItemStack.of(Material.ENCHANTED_BOOK);
        unbreaking.setData(DataComponentTypes.STORED_ENCHANTMENTS, ItemEnchantments.itemEnchantments().add(Enchantment.UNBREAKING, 3).build());
        check("enchanted books must have the same enchantment", Items.matches(Items.template(mending), mending.clone()) && !Items.matches(Items.template(mending), unbreaking), null);
        check("the name shows the enchantment", Items.plain(Items.describe(mending)).contains("Mending"), Items.plain(Items.describe(mending)));

        ItemStack box = ItemStack.of(Material.SHULKER_BOX);
        ItemStack full = box.clone();
        full.setData(DataComponentTypes.CONTAINER, io.papermc.paper.datacomponent.item.ItemContainerContents.containerContents().add(ItemStack.of(Material.DIAMOND, 64)).build());
        check("a full shulker box doesn't count as an empty one", !Items.matches(box, full) && Items.matches(Items.template(full), box), null);

        check("items survive encoding", Items.decode(Items.encode(mending)).isSimilar(mending), null);
    }

    private void saving() throws Exception {
        File tmp = new File(plugin.getDataFolder(), "selftest-post.json");
        Store a = new Store(tmp);
        Store.Mail m = new Store.Mail();
        m.id = a.nextId();
        m.to = UUID.randomUUID().toString();
        m.fromName = "test";
        m.text = "hello";
        m.setStacks(List.of(ItemStack.of(Material.DIAMOND, 3)));
        a.add(m);
        Store.Bounty b = bounty(64, 5);
        b.id = a.nextId();
        b.wanted = Items.encode(ItemStack.of(Material.COPPER_INGOT));
        b.rewards.get(0).item = Items.encode(ItemStack.of(Material.DIAMOND));
        Ledger.deliver(b, "A", "Alex", 10);
        a.add(b);
        a.save();
        Store back = new Store(tmp);
        back.load();
        Store.Mail m2 = back.mail(m.id);
        Store.Bounty b2 = back.bounty(b.id);
        check("mail saves and loads with its items", m2 != null && m2.stacks().get(0).getAmount() == 3 && "hello".equals(m2.text), null);
        check("bounties save and load with contributors", b2 != null && b2.delivered == 10 && b2.contributors.get("A").delivered == 10
                && b2.wanted().getType() == Material.COPPER_INGOT, null);
        check("ids keep counting after a reload", back.nextId() == 3, null);
        tmp.delete();
    }
}
