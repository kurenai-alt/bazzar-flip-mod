package com.bazaarflip.core;

import java.util.ArrayList;
import java.util.List;

/** 予算を上位の品目に等分して、それぞれ何個買うかを割り振る。 */
public final class Allocator {

    /** 1品目への割り振り。 */
    public record Allocation(FlipResult result, long qty, double cost, double profit) {
    }

    private Allocator() {
    }

    /**
     * ranked の先頭 n 件に budget を等分する。各品目は 予算÷件数 の範囲で買える個数だけ買う。
     * 端数のコインは使わない。売り切ったときの利益は 1個あたり利益 × 個数。
     */
    public static List<Allocation> split(List<FlipResult> ranked, double budget, int n) {
        List<Allocation> out = new ArrayList<>();
        int count = Math.min(Math.max(n, 1), ranked.size());
        if (count == 0 || budget <= 0) return out;
        double share = budget / count;
        for (int i = 0; i < count; i++) {
            FlipResult r = ranked.get(i);
            long qty = (long) Math.floor(share / r.buyPrice());
            if (qty <= 0) continue;
            out.add(new Allocation(r, qty, qty * r.buyPrice(), qty * r.profitPerItem()));
        }
        return out;
    }
}
