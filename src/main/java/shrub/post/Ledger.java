package shrub.post;

import java.util.*;

/**
 * Bounty payouts. Anyone can deliver part of a bounty and is paid straight away for what they
 * delivered: for each reward item, floor(reward × delivered ÷ wanted). What can't be split
 * evenly is handed out when the bounty closes, largest leftover share first, so a single
 * enchanted sword goes to whoever delivered most rather than whoever delivered last.
 *
 * If the bounty is cancelled or expires, contributors get their share of what they delivered
 * (rounded to the nearest item overall) and the poster gets the rest back.
 *
 * Every item is accounted for: paid out + refunded always equals the reward.
 */
final class Ledger {
    private Ledger() { }

    /** Items for each contributor (by UUID) per reward line, plus anything going back to the poster. */
    static final class Shares {
        final Map<String, long[]> contributors = new LinkedHashMap<>();
        long[] refund;

        long[] of(String who, int lines) { return contributors.computeIfAbsent(who, k -> new long[lines]); }

        void add(Shares o) {
            for (Map.Entry<String, long[]> e : o.contributors.entrySet()) {
                long[] mine = of(e.getKey(), e.getValue().length);
                for (int i = 0; i < mine.length; i++) mine[i] += e.getValue()[i];
            }
            if (o.refund != null) refund = o.refund;
        }

        boolean any(String who) {
            long[] a = contributors.get(who);
            if (a != null) for (long x : a) if (x > 0) return true;
            return false;
        }
    }

    /** Records n items delivered by `who`, pays what that has earned, and settles the bounty if it's now complete. */
    static Shares deliver(Store.Bounty b, String who, String name, long n) {
        n = Math.min(n, b.needed());
        Shares s = new Shares();
        if (n <= 0) return s;
        Store.Contributor c = b.contributors.computeIfAbsent(who, k -> new Store.Contributor());
        c.name = name;
        while (c.paid.size() < b.rewards.size()) c.paid.add(0L);
        c.delivered += n;
        b.delivered += n;
        long[] mine = s.of(who, b.rewards.size());
        for (int i = 0; i < b.rewards.size(); i++) {
            Store.Reward r = b.rewards.get(i);
            long due = Math.min(r.left, r.total * c.delivered / b.amount - c.paid.get(i));
            if (due <= 0) continue;
            mine[i] += due;
            c.paid.set(i, c.paid.get(i) + due);
            r.left -= due;
        }
        if (b.delivered >= b.amount) s.add(settle(b, true));
        return s;
    }

    /** Hands out everything still held for a bounty. complete = all delivered; otherwise it was cancelled or expired. */
    static Shares settle(Store.Bounty b, boolean complete) {
        Shares s = new Shares();
        int lines = b.rewards.size();
        s.refund = new long[lines];
        for (Store.Contributor c : b.contributors.values()) while (c.paid.size() < lines) c.paid.add(0L);
        for (int i = 0; i < lines; i++) {
            Store.Reward r = b.rewards.get(i);
            long paid = 0;
            for (Store.Contributor c : b.contributors.values()) paid += c.paid.get(i);
            // what contributors have earned in total: all of it, or their share of what was delivered, rounded
            long pool = complete ? r.total : (2 * r.total * b.delivered + b.amount) / (2 * b.amount);
            long extra = Math.max(0, Math.min(pool - paid, r.left));
            if (extra > 0) {
                final long total = r.total;
                List<Map.Entry<String, Store.Contributor>> order = new ArrayList<>(b.contributors.entrySet());
                // biggest unpaid fraction first; the sort is stable, so ties go to whoever delivered first
                order.sort(Comparator.comparingLong(e -> -(total * e.getValue().delivered % b.amount)));
                for (long k = 0; k < extra; k++) {
                    Map.Entry<String, Store.Contributor> e = order.get((int) (k % order.size()));
                    s.of(e.getKey(), lines)[i]++;
                    e.getValue().paid.set(i, e.getValue().paid.get(i) + 1);
                    r.left--;
                }
            }
            s.refund[i] = r.left;
            r.left = 0;
        }
        return s;
    }
}
