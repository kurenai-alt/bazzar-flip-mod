package com.bazaarflip.core;

/**
 * Bazaar の1商品の価格スナップショット。
 *
 * @param id             商品ID（例: ENCHANTED_DIAMOND）
 * @param topBuyOrder    一番高い買い注文の単価（ここ+0.1で買い注文を出す）
 * @param lowestSellOffer 一番安い売り注文の単価（ここ-0.1で売り注文を出す）
 * @param instaSellWeek  直近7日で即売りされた個数（= 買い注文が約定した量）
 * @param instaBuyWeek   直近7日で即買いされた個数（= 売り注文が約定した量）
 * @param buyOrderCount  買い注文の件数（競争相手の多さ）
 * @param sellOfferCount 売り注文の件数
 * @param sellSummaryAmount API の sell_summary にある各注文の amount 合計（一覧が無ければ -1）
 * @param sellVolume     quick_status.sellVolume（sellSummaryAmount が取れないときの代用）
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
        double sellVolume
) {
    /**
     * sales backlog（売れ残り日数）。
     *
     *   backlog日数 = 売り注文の総数量 ÷ (sellMovingWeek ÷ 7)
     *
     * 注意: この式は参考サイトの式を確認できていないため推測で決めたもの。
     *   - 「売り注文の総数量」は sell_summary の amount 合計を使い、一覧が無ければ quick_status.sellVolume で代用する。
     *   - API の名前は直感と逆で、sell_summary と sellMovingWeek はどちらも「即売り側」
     *     （＝買い注文の板と、それが約定した量）を表す。つまりこの値は
     *     「今ある買い注文の板が、即売りで何日分か」になる。自分の売り注文が売れるまでの日数を
     *     見たい場合は buy_summary ÷ (buyMovingWeek ÷ 7) の方が近い可能性がある。
     *   - sell_summary は API 側で上位の注文だけに切り詰められているため、合計は実際より小さく出ることがある。
     *   - sellMovingWeek が 0 の品目は売れないものとして無限大を返す（フィルタ有効時は除外される）。
     */
    public double backlogDays() {
        if (sellMovingWeek() <= 0) return Double.POSITIVE_INFINITY;
        double amount = sellSummaryAmount >= 0 ? sellSummaryAmount : sellVolume;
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
