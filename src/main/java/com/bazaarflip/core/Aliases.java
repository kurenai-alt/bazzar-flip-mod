package com.bazaarflip.core;

import java.util.Locale;
import java.util.Map;

/**
 * ゲーム内の名前と Bazaar API の商品IDがずれているものの読み替え表。
 * 例: ゲーム内で「Enchanted Clay」と呼ばれる注文は、API では ENCHANTED_CLAY_BLOCK
 * （買い注文の価格がブロックの価格と一致することを確認済み）。
 */
public final class Aliases {
    private static final Map<String, String> ALIAS = Map.of(
            "ENCHANTED_CLAY", "ENCHANTED_CLAY_BLOCK",
            // ゲーム内の「Agatha's Coupon」は API では AGATHA_COUPON（所有格の s は付かない）
            "AGATHA'S_COUPON", "AGATHA_COUPON",
            "AGATHAS_COUPON", "AGATHA_COUPON"
    );

    private Aliases() {
    }

    /** 商品IDを大文字にして、別名があれば API 側のIDに読み替える。 */
    public static String resolve(String id) {
        String up = id.toUpperCase(Locale.ROOT);
        return ALIAS.getOrDefault(up, up);
    }
}
