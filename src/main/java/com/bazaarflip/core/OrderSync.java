package com.bazaarflip.core;

import java.util.List;
import java.util.Set;

/**
 * Manage Orders 画面に出ている注文と、登録済みの注文を突き合わせる。
 * 画面に出ていない登録は「キャンセルされた」か「全部売れた/買えた」ので削除する。
 * 画面に注文が1件も読めなかった場合は何もしない（読み取り失敗で全部消さないため）。
 */
public final class OrderSync {
    private OrderSync() {
    }

    /** 注文の照合キー。例: "POTATO:B" / "POTATO:S"。 */
    public static String key(String id, boolean sell) {
        return id.toUpperCase(java.util.Locale.ROOT) + (sell ? ":S" : ":B");
    }

    /**
     * seenKeys は画面で見つかった注文のキー。登録済みのうち、画面に無いものを削除して件数を返す。
     * seenKeys が空なら何もしない（0 を返す）。
     */
    public static int removeMissing(List<MyOrder> registered, Set<String> seenKeys) {
        if (seenKeys.isEmpty()) return 0;
        int before = registered.size();
        registered.removeIf(o -> !seenKeys.contains(key(o.id, o.sell)));
        return before - registered.size();
    }
}
