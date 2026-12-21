package com.bazaarflip.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 「本物のフリップか怪しい」場合の警告。表示だけで、注文の操作はしない。
 *
 *   (a) MARGIN_SPIKE  利益率が直近の中央値の marginMultiple 倍を超えた
 *                     （中央値は PriceHistory の5分ごとの記録から、medianHours 時間ぶん）
 *   (b) THIN_BOOK     一番安い売り注文と2番目の差（%）が thinGapPercent 以上で、
 *                     一番安い売り注文の数量が予算で買える個数より少ない
 *   (c) SHORT_STREAK  利益が出ている時間（20秒の記録で数えた）が streakMinutes 分未満
 *
 * BAZAAR モードの品目だけが対象（NPC売りは板を使わないため）。
 * 各しきい値は 0 以下にすると、その警告を出さない。
 */
public final class Warnings {

    /** しきい値。Gson で保存するため public。 */
    public static final class Thresholds {
        /** (a) 利益率がこの倍率を超えたら警告。 */
        public double marginMultiple = 3.0;
        /** (a) 中央値を取る期間（時間）。 */
        public double medianHours = 24;
        /** (a) 中央値の計算に必要な最低件数（5分ごとの記録。12 = 約1時間ぶん）。 */
        public int minMedianSamples = 12;
        /** (b) 一番安い売り注文と2番目の差（%）。 */
        public double thinGapPercent = 10;
        /** (c) 利益が続いている時間（分）。これより短ければ警告。 */
        public double streakMinutes = 5;
        /** (d) 同値の先行が、即売りの流れで埋まるまでの時間（時間）。これ以上なら警告。 */
        public double crowdedHours = 6;
    }

    public enum Kind { MARGIN_SPIKE, THIN_BOOK, SHORT_STREAK, CROWDED }

    public record Warning(Kind kind, String text) {
    }

    private Warnings() {
    }

    /** 履歴を使って判定する。median と streak は PriceHistory から取る。 */
    public static List<Warning> evaluate(FlipResult r, Thresholds t, PriceHistory history, long now,
                                         double taxRate, double minMarginPercent) {
        if (r == null || r.npcSell()) return List.of();
        String id = r.product().id();
        double median = history.medianMarginPercent(id, now, t.medianHours, taxRate, t.minMedianSamples);
        double streak = history.streakMinutes(id, now, minMarginPercent, taxRate);
        return check(r, t, median, streak);
    }

    /**
     * 判定本体。medianMarginPercent は NaN なら (a) を判定しない。
     * streakMinutes は -1 なら (c) を判定しない（始まりが分からない）。
     */
    public static List<Warning> check(FlipResult r, Thresholds t, double medianMarginPercent, double streakMinutes) {
        if (r == null || r.npcSell()) return List.of();
        List<Warning> out = new ArrayList<>();
        Product p = r.product();

        if (t.marginMultiple > 0 && !Double.isNaN(medianMarginPercent) && medianMarginPercent > 0
                && r.marginPercent() > t.marginMultiple * medianMarginPercent) {
            out.add(new Warning(Kind.MARGIN_SPIKE, String.format(
                    "利益率 %.1f%% が直近中央値 %.1f%% の %.1f 倍を超えています（異常値の可能性）",
                    r.marginPercent(), medianMarginPercent, r.marginPercent() / medianMarginPercent)));
        }

        if (t.thinGapPercent > 0 && p.lowestSellOffer() > 0) {
            boolean hasSecond = p.secondSellOffer() > 0;
            double gap = hasSecond ? (p.secondSellOffer() - p.lowestSellOffer()) / p.lowestSellOffer() * 100
                    : Double.POSITIVE_INFINITY;
            if (gap >= t.thinGapPercent && p.lowestSellQty() < r.budgetQty()) {
                String gapText = hasSecond ? String.format("%.1f%%", gap) : "2番目の売り注文が無い";
                out.add(new Warning(Kind.THIN_BOOK, "売り注文が薄い: 最安 " + FlipResult.coins(p.lowestSellQty())
                        + " 個 < 購入 " + FlipResult.coins(r.budgetQty()) + " 個、2番目との差 " + gapText));
            }
        }

        double queue = r.queueHours();
        if (t.crowdedHours > 0 && !Double.isInfinite(queue) && queue >= t.crowdedHours) {
            out.add(new Warning(Kind.CROWDED, String.format(
                    "同値の先行が多い: 先に埋まるまで約 %.1f 時間（先行 %s 個）", queue, FlipResult.coins(r.queueAhead()))));
        }

        if (t.streakMinutes > 0 && streakMinutes >= 0 && streakMinutes < t.streakMinutes) {
            out.add(new Warning(Kind.SHORT_STREAK, String.format(
                    "利益が %.0f 分しか続いていません（しきい値 %.0f 分）", streakMinutes, t.streakMinutes)));
        }
        return out;
    }
}
