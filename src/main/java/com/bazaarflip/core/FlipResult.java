package com.bazaarflip.core;

/**
 * 1品目のフリップ評価結果。
 *
 * @param buyPrice      出すべき買い注文の単価
 * @param sellPrice     出すべき売り注文の単価
 * @param profitPerItem 税引き後の1個あたり利益
 * @param marginPercent 利益率（%）
 * @param hourlyVolume  1時間あたりの市場の約定量（推定）
 * @param hourlyItems   1時間に自分が回せる見込み個数
 * @param profitPerHour 1時間あたりの見込み利益
 * @param backlogDays   sales backlog（売れ残り日数）。定義は {@link Product#backlogDays()}
 * @param budgetQty     /bzflip budget の予算で買える個数 = floor(予算 ÷ 買い注文価格)
 * @param budgetCost    その個数を買うのにかかるコイン
 * @param budgetProfit  その個数をすべて売ったときの利益（総利益）
 * @param npcSell       NPCモードで計算したか（sellPrice は NPC 価格、backlogDays は NaN）
 * @param buyFillDays   予算の個数ぶんの買い注文が埋まるまでの目安（日）。
 *                      = 個数 ÷ (即売り量/週 ÷ 7)。市場の即売りがすべて自分の注文に来た場合の最短の目安（推定）
 * @param sellFillDays  同じ個数の売り注文が売り切れるまでの目安（日）。= 個数 ÷ (即買い量/週 ÷ 7)。NPC売りなら 0
 * @param queueAhead    一番高い買い注文の価格帯に既にある数量 D（取り分 Q/(D+Q) の D）
 */
public record FlipResult(
        Product product,
        double buyPrice,
        double sellPrice,
        double profitPerItem,
        double marginPercent,
        double hourlyVolume,
        long hourlyItems,
        double profitPerHour,
        double backlogDays,
        long budgetQty,
        double budgetCost,
        double budgetProfit,
        boolean npcSell,
        double buyFillDays,
        double sellFillDays,
        double queueAhead
) {
    /** 同じ価格に先に並んでいる数量を、即売りの流れで埋め切るまでの時間（時間）。流れが無ければ無限大。 */
    public double queueHours() {
        double flow = product.instaSellWeek() / 168.0;
        return flow <= 0 ? Double.POSITIVE_INFINITY : queueAhead / flow;
    }

    /** 自分の取り分 Q/(D+Q)（買い側）。 */
    public double buyShare() {
        return FlipCalculator.share(queueAhead, budgetQty);
    }

    /** 買って売り切るまでの合計の目安（日）。 */
    public double cycleDays() {
        return buyFillDays + sellFillDays;
    }

    /** 予算の個数を 71,680 個ずつの注文に分けたときの注文数。 */
    public long orderCount() {
        return (budgetQty + FlipCalculator.MAX_ORDER_SIZE - 1) / FlipCalculator.MAX_ORDER_SIZE;
    }

    /** 最後の注文の個数（全部が満杯なら 71,680）。 */
    public long lastOrderSize() {
        long rest = budgetQty % FlipCalculator.MAX_ORDER_SIZE;
        return rest == 0 ? Math.min(budgetQty, FlipCalculator.MAX_ORDER_SIZE) : rest;
    }

    /** 売値の表示。NPC売りなら "3(NPC)"。 */
    public String sellLabel() {
        return coins(sellPrice) + (npcSell ? "(NPC)" : "");
    }

    /**
     * 売れ残り期間の表示。NPC売りなら "NPC"。
     * sellVolume から出した値は「約」、一覧の合計（下限）から出した値は「最低」を付ける。
     */
    public String backlogLabel() {
        if (npcSell) return "NPC";
        String d = backlog(backlogDays);
        if (Double.isInfinite(backlogDays) || Double.isNaN(backlogDays)) return d;
        return (product.backlogFromVolume() ? "約" : "最低") + d;
    }

    /** 売れ残り期間の表示。1時間未満は分（45m）、1日未満は時間（18.5h）、それ以上は日（2.3d）。無限大は ∞。 */
    public static String backlog(double days) {
        if (Double.isInfinite(days) || Double.isNaN(days)) return "∞";
        if (days * 24 < 1) return String.format("%.0fm", days * 24 * 60);
        if (days < 1) return String.format("%.1fh", days * 24);
        return days(days) + "d";
    }

    /** 3.2 のような日数の数値表示。無限大は ∞。 */
    public static String days(double d) {
        if (Double.isInfinite(d) || Double.isNaN(d)) return "∞";
        return d >= 100 ? String.format("%.0f", d) : String.format("%.1f", d);
    }

    /** 1,234,567 -> 1.23M のような短い表記。 */
    public static String coins(double v) {
        double a = Math.abs(v);
        if (a >= 1e9) return String.format("%.2fB", v / 1e9);
        if (a >= 1e6) return String.format("%.2fM", v / 1e6);
        if (a >= 1e3) return String.format("%.1fk", v / 1e3);
        return String.format("%.1f", v);
    }
}
