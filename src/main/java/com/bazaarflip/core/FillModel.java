package com.bazaarflip.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 実際の約定から、取り分モデル（FlipCalculator.sideRate）の補正係数を学習する。
 *
 * 1件の約定 = 注文を出してから全部埋まるまでの記録。
 *   実測の約定速度 = 数量 ÷ 経過時間（時間）
 *   比率 = 実測 ÷ 登録時に見込んでいた約定速度（補正前）
 * 比率の中央値を補正係数にする。件数が MIN_SAMPLES 未満なら 1.0（補正しない）。
 *
 * 注意: 全部埋まった注文だけを記録するため、遅く埋まって残った注文は入らず、
 * 係数はやや強気に出る（推定）。部分約定はチャットに出ないと考えている。
 */
public final class FillModel {
    /** 補正係数を使い始めるのに必要な約定の件数。 */
    public static final int MIN_SAMPLES = 3;
    /** 補正係数の下限・上限（極端な値で予測が暴れないように）。 */
    public static final double MIN_FACTOR = 0.25;
    public static final double MAX_FACTOR = 2.0;
    /** 保存する約定の件数の上限（古いものから捨てる）。 */
    public static final int MAX_KEEP = 50;
    /** これより短い経過時間の約定は除外する（ノイズが大きいため）。 */
    public static final double MIN_HOURS = 1.0 / 60;

    private FillModel() {
    }

    /** 1件の約定の記録。Gson で保存するため public。 */
    public static final class Fill {
        public String id = "";
        public boolean sell;
        public long qty;
        public double hours;
        public double expectedPerHour;

        public Fill() {
        }

        public Fill(String id, boolean sell, long qty, double hours, double expectedPerHour) {
            this.id = id;
            this.sell = sell;
            this.qty = qty;
            this.hours = hours;
            this.expectedPerHour = expectedPerHour;
        }

        /** 実測の約定速度（個/時）。 */
        public double realizedPerHour() {
            return qty / hours;
        }
    }

    /**
     * 注文が埋まったときの約定記録を作る。登録時刻や見込みが無い（0）注文、または経過時間が短すぎる場合は null。
     *
     * @param filledAt 約定した時刻（ミリ秒）
     */
    public static Fill fromOrder(MyOrder o, long qty, long filledAt) {
        if (o.placedAt <= 0 || o.expectedPerHour <= 0 || qty <= 0) return null;
        double hours = (filledAt - o.placedAt) / 3_600_000.0;
        if (hours < MIN_HOURS) return null;
        return new Fill(o.id, o.sell, qty, hours, o.expectedPerHour);
    }

    /** 記録を追加し、上限を超えたら古いものから捨てる。 */
    public static void add(List<Fill> fills, Fill f) {
        fills.add(f);
        while (fills.size() > MAX_KEEP) fills.remove(0);
    }

    /** 補正係数（比率の中央値を MIN_FACTOR〜MAX_FACTOR に収めたもの）。件数が足りなければ 1.0。 */
    public static double factor(List<Fill> fills) {
        List<Double> ratios = new ArrayList<>();
        for (Fill f : fills) {
            if (f == null || f.expectedPerHour <= 0 || f.hours <= 0 || f.qty <= 0) continue;
            ratios.add(f.realizedPerHour() / f.expectedPerHour);
        }
        if (ratios.size() < MIN_SAMPLES) return 1.0;
        Collections.sort(ratios);
        int n = ratios.size();
        double median = n % 2 == 1 ? ratios.get(n / 2) : (ratios.get(n / 2 - 1) + ratios.get(n / 2)) / 2;
        return Math.max(MIN_FACTOR, Math.min(MAX_FACTOR, median));
    }
}
