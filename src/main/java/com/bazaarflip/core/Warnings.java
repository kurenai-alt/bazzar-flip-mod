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
 *   (d) CROWDED       同値の先行が、即売りの流れで埋まるまで crowdedHours 時間以上
 *
 * 罠（TRAP。通常の価格と比べる。フリップ一覧から外せる）
 *   (e) TRAP_CRASH    即売り価格が通常より crashPercent % 以上安い（投げ売り・暴落）
 *   (f) TRAP_PUMP     即買い価格が通常より pumpPercent % 以上高い（買い上げ）
 *   (g) GAP_WIDE      売りと買いの差が通常の差の gapMultiple 倍以上（板が急に開いた）
 *
 * 通常の価格は PriceHistory の記録の中央値（最大7日）。記録が normalMinSamples 件未満なら (e)〜(g) は判定しない。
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
        /** (e) 即売り価格が通常より、この%以上安いと投げ売りとみなす。 */
        public double crashPercent = 30;
        /** (f) 即買い価格が通常より、この%以上高いと買い上げとみなす。 */
        public double pumpPercent = 40;
        /** (g) 売りと買いの差が通常の差のこの倍以上なら警告。 */
        public double gapMultiple = 3;
        /** (e)〜(g) の通常の価格に必要な記録の件数（5分ごと。288 = 24時間ぶん）。 */
        public int normalMinSamples = 288;
    }

    public enum Kind { MARGIN_SPIKE, THIN_BOOK, SHORT_STREAK, CROWDED, TRAP_CRASH, TRAP_PUMP, GAP_WIDE }

    public record Warning(Kind kind, String text) {
        /** 罠か（フリップ一覧から外す対象）。 */
        public boolean isTrap() {
            return kind == Kind.TRAP_CRASH || kind == Kind.TRAP_PUMP || kind == Kind.GAP_WIDE;
        }
    }

    private Warnings() {
    }

    /** 罠の警告が一つでもあるか。 */
    public static boolean hasTrap(List<Warning> ws) {
        for (Warning w : ws) {
            if (w.isTrap()) return true;
        }
        return false;
    }

    /** 履歴を使って判定する。median・streak・通常の価格は PriceHistory から取る。 */
    public static List<Warning> evaluate(FlipResult r, Thresholds t, PriceHistory history, long now,
                                         double taxRate, double minMarginPercent) {
        if (r == null || r.npcSell()) return List.of();
        String id = r.product().id();
        double median = history.medianMarginPercent(id, now, t.medianHours, taxRate, t.minMedianSamples);
        double streak = history.streakMinutes(id, now, minMarginPercent, taxRate);
        PriceHistory.Normal normal = history.normal(id, t.normalMinSamples);
        return check(r, t, median, streak, normal);
    }

    /** 罠の判定なしで (a)〜(d) を判定する。 */
    public static List<Warning> check(FlipResult r, Thresholds t, double medianMarginPercent, double streakMinutes) {
        return check(r, t, medianMarginPercent, streakMinutes, null);
    }

    /**
     * 判定本体。medianMarginPercent は NaN なら (a) を判定しない。
     * streakMinutes は -1 なら (c) を判定しない（始まりが分からない）。
     * normal が null なら (e)〜(g) を判定しない。
     */
    public static List<Warning> check(FlipResult r, Thresholds t, double medianMarginPercent, double streakMinutes,
                                      PriceHistory.Normal normal) {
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

        if (normal != null) traps(out, p, t, normal);
        return out;
    }

    private static void traps(List<Warning> out, Product p, Thresholds t, PriceHistory.Normal n) {
        if (t.crashPercent > 0 && n.topBuy() > 0 && p.topBuyOrder() > 0
                && p.topBuyOrder() <= n.topBuy() * (1 - t.crashPercent / 100)) {
            out.add(new Warning(Kind.TRAP_CRASH, String.format(
                    "即売り価格 %.1f が通常 %.1f より %.0f%% 安い（投げ売り・暴落の可能性）",
                    p.topBuyOrder(), n.topBuy(), (1 - p.topBuyOrder() / n.topBuy()) * 100)));
        }
        if (t.pumpPercent > 0 && n.lowSell() > 0 && p.lowestSellOffer() > 0
                && p.lowestSellOffer() >= n.lowSell() * (1 + t.pumpPercent / 100)) {
            out.add(new Warning(Kind.TRAP_PUMP, String.format(
                    "即買い価格 %.1f が通常 %.1f より %.0f%% 高い（買い上げの可能性）",
                    p.lowestSellOffer(), n.lowSell(), (p.lowestSellOffer() / n.lowSell() - 1) * 100)));
        }
        double gap = p.lowestSellOffer() - p.topBuyOrder();
        if (t.gapMultiple > 0 && n.gap() > 0 && p.topBuyOrder() > 0 && p.lowestSellOffer() > 0
                && gap >= t.gapMultiple * n.gap()) {
            out.add(new Warning(Kind.GAP_WIDE, String.format(
                    "売りと買いの差 %.1f が通常の差 %.1f の %.1f 倍（板が急に開いた）", gap, n.gap(), gap / n.gap())));
        }
    }
}
