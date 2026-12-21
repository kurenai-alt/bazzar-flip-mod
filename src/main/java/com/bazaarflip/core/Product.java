package com.bazaarflip.core;

/**
 * Bazaar の1商品の価格スナップショット。
 *
 * @param id              商品ID（例: ENCHANTED_DIAMOND）
 * @param topBuyOrder     一番高い買い注文の単価（ここ+0.1で買い注文を出す）
 * @param lowestSellOffer 一番安い売り注文の単価（ここ-0.1で売り注文を出す）
 * @param instaSellWeek   直近7日で即売りされた個数（= 買い注文が約定した量）
 * @param instaBuyWeek    直近7日で即買いされた個数（= 売り注文が約定した量）
 * @param buyOrderCount   買い注文の件数（競争相手の多さ）
 * @param sellOfferCount  売り注文の件数
 * @param sellSummaryAmount API の sell_summary（買い注文の価格帯ごとの一覧）の amount 合計。一覧が無ければ -1。
 *                        一覧は上位の価格帯だけに切り詰められることがあるため、総量より小さくなることがある。
 * @param sellVolume      quick_status.sellVolume（買い注文の総数量）。項目が無ければ -1。
 * @param topBuyQty       一番高い買い注文の価格帯にある数量（その価格で先に並んでいる数量 D）。無ければ 0。
 * @param lowestSellQty   一番安い売り注文の価格帯にある数量。無ければ 0。
 * @param secondSellOffer 2番目に安い売り注文の単価。無ければ 0。
 */
public record Product(
        String id,
        double topBuyOrder,
        double lowestSellOffer,
        double instaSellWeek,
        double instaBuyWeek,
        int buyOrderCount,
        int sellOfferCount,
        double sellSummaryAmount,
        double sellVolume,
        double topBuyQty,
        double lowestSellQty,
        double secondSellOffer
) {
    /** 深さの情報を持たない旧形式の呼び出し用（テストや簡易な利用）。 */
    public Product(String id, double topBuyOrder, double lowestSellOffer, double instaSellWeek, double instaBuyWeek,
                   int buyOrderCount, int sellOfferCount, double sellSummaryAmount, double sellVolume) {
        this(id, topBuyOrder, lowestSellOffer, instaSellWeek, instaBuyWeek, buyOrderCount, sellOfferCount,
                sellSummaryAmount, sellVolume, 0, 0, 0);
    }

    /**
     * sales backlog（売れ残り）の総数量。
     *   1. quick_status.sellVolume があれば、それを使う（実データで一覧の合計と一致することを確認済み）。
     *   2. 無ければ sell_summary の amount 合計（切り詰められているので下限）。
     *   3. どちらも無ければ NaN。
     */
    public double backlogAmount() {
        if (sellVolume >= 0) return sellVolume;
        if (sellSummaryAmount >= 0) return sellSummaryAmount;
        return Double.NaN;
    }

    /** 総数量に sellVolume を使ったか。false なら sell_summary の合計（下限）。 */
    public boolean backlogFromVolume() {
        return sellVolume >= 0;
    }

    /**
     * sales backlog（売れ残り日数）。
     *
     *   backlog日数 = backlogAmount() ÷ (sellMovingWeek ÷ 7)
     *
     * sellMovingWeek が 0 の品目は売れないものとして無限大を返す。
     */
    public double backlogDays() {
        double amount = backlogAmount();
        if (Double.isNaN(amount)) return Double.NaN;
        if (sellMovingWeek() <= 0) return Double.POSITIVE_INFINITY;
        return amount / (sellMovingWeek() / 7.0);
    }

    /** API の名前に合わせた別名（週間の即売り量）。 */
    public double sellMovingWeek() {
        return instaSellWeek;
    }

    /** ENCHANTED_DIAMOND -> Enchanted Diamond のような簡易表示名。 */
    public String displayName() {
        StringBuilder sb = new StringBuilder();
        for (String w : id.split("[_:]")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1).toLowerCase());
        }
        return sb.toString();
    }
}
