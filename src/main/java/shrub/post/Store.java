package shrub.post;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.bukkit.inventory.ItemStack;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;

/**
 * Everything ShrubPost holds: mail (letters and parcels) and bounties, including the items in
 * them. Kept in memory and written to post.json after every change, atomically, so a crash
 * leaves either the old file or the new one - never half of one.
 */
final class Store {

    /** A letter, or a parcel when it has items. Text is the letter, or the parcel's note. */
    static final class Mail {
        int id;
        String to;                      // UUID
        String from;                    // UUID, or null for the server / the bounty board
        String fromName;
        long sent;
        String text = "";
        boolean read;
        List<String> items = new ArrayList<>();   // encoded stacks
        int bounty;                     // deliveries for this bounty collect in one parcel

        boolean parcel() { return !items.isEmpty(); }

        List<ItemStack> stacks() {
            List<ItemStack> out = new ArrayList<>();
            for (String s : items) out.add(Items.decode(s));
            return out;
        }

        void setStacks(List<ItemStack> stacks) {
            items.clear();
            for (ItemStack s : stacks) if (s != null && !s.isEmpty()) items.add(Items.encode(s));
        }
    }

    static final class Reward {
        String item;                    // encoded, amount 1
        long total;
        long left;                      // still held by the board
        transient ItemStack cached;

        ItemStack item() {
            if (cached == null) cached = Items.decode(item);
            return cached.clone();
        }
    }

    static final class Contributor {
        String name;
        long delivered;
        List<Long> paid = new ArrayList<>();   // per reward line
    }

    static final class Bounty {
        int id;
        String poster;                  // UUID
        String posterName;
        String wanted;                  // encoded template, amount 1
        long amount;
        long delivered;
        long created;
        long expires;
        String state = OPEN;
        long closed;
        List<Reward> rewards = new ArrayList<>();
        LinkedHashMap<String, Contributor> contributors = new LinkedHashMap<>();
        transient ItemStack cached;

        static final String OPEN = "open", DONE = "done", CANCELLED = "cancelled", EXPIRED = "expired";

        boolean open() { return OPEN.equals(state); }

        long needed() { return amount - delivered; }

        ItemStack wanted() {
            if (cached == null) cached = Items.decode(wanted);
            return cached.clone();
        }

        List<Map.Entry<ItemStack, Long>> rewardLines(boolean leftOnly) {
            List<Map.Entry<ItemStack, Long>> out = new ArrayList<>();
            for (Reward r : rewards) out.add(new AbstractMap.SimpleEntry<>(r.item(), leftOnly ? r.left : r.total));
            return out;
        }
    }

    private static final class Saved {
        int nextId = 1;
        int nextBounty = 1;
        List<Mail> mail = new ArrayList<>();
        List<Bounty> bounties = new ArrayList<>();
    }

    private final File file;
    final Gson gson = new GsonBuilder().disableHtmlEscaping().create();
    private Saved data = new Saved();

    Store(File file) { this.file = file; }

    void load() throws IOException {
        if (!file.exists()) return;
        try (Reader r = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            Saved s = gson.fromJson(r, Saved.class);
            if (s != null) data = s;
        }
        if (data.mail == null) data.mail = new ArrayList<>();
        if (data.bounties == null) data.bounties = new ArrayList<>();
    }

    void save() throws IOException {
        file.getParentFile().mkdirs();
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(gson.toJson(data).getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    int nextId() { return data.nextId++; }

    /** Bounties have their own numbers, so the first one is #1. */
    int nextBountyId() { return data.nextBounty++; }

    // ------------------------------------------------------------------ mail

    List<Mail> mailFor(UUID who) {
        String id = who.toString();
        List<Mail> out = new ArrayList<>();
        for (Mail m : data.mail) if (m.to.equals(id)) out.add(m);
        // parcels and unread letters first, newest first within each
        out.sort(Comparator.comparing((Mail m) -> !(m.parcel() || !m.read)).thenComparing(m -> -m.sent));
        return out;
    }

    Mail mail(int id) {
        for (Mail m : data.mail) if (m.id == id) return m;
        return null;
    }

    void add(Mail m) { data.mail.add(m); }

    void remove(Mail m) { data.mail.remove(m); }

    /** The uncollected parcel that deliveries for a bounty are being added to, if any. */
    Mail bountyParcel(UUID to, int bounty) {
        for (Mail m : data.mail) if (m.bounty == bounty && m.to.equals(to.toString()) && m.parcel()) return m;
        return null;
    }

    long count(UUID to, String from, boolean parcels) {
        return data.mail.stream().filter(m -> m.to.equals(to.toString()) && from.equals(m.from)
                && (parcels ? m.parcel() : !m.parcel() && !m.read)).count();
    }

    /** Deletes read letters older than the cutoff and closed bounties older than 30 days. Returns true if anything went. */
    boolean prune(long readLetterCutoff) {
        long bountyCutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000;
        boolean a = data.mail.removeIf(m -> !m.parcel() && m.read && m.sent < readLetterCutoff);
        boolean b = data.bounties.removeIf(x -> !x.open() && x.closed < bountyCutoff);
        return a || b;
    }

    // ------------------------------------------------------------------ bounties

    List<Bounty> openBounties() {
        List<Bounty> out = new ArrayList<>();
        for (Bounty b : data.bounties) if (b.open()) out.add(b);
        out.sort(Comparator.comparingLong((Bounty b) -> -b.created));
        return out;
    }

    Bounty bounty(int id) {
        for (Bounty b : data.bounties) if (b.id == id) return b;
        return null;
    }

    void add(Bounty b) { data.bounties.add(b); }

    long openCount(UUID poster) {
        return data.bounties.stream().filter(b -> b.open() && b.poster.equals(poster.toString())).count();
    }

    /** A deep copy, for working out what a delivery would pay without changing anything. */
    Bounty copy(Bounty b) { return gson.fromJson(gson.toJson(b), Bounty.class); }
}
