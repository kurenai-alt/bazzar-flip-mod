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
 */
public record Product(
        String id,
        double topBuyOrder,
        double lowestSellOffer,
        double instaSellWeek,
        double instaBuyWeek,
        int buyOrderCount,
        int sellOfferCount
) {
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
