package com.bazaarflip.core;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bazaar の注文に関するチャットメッセージを読み取る。
 * 確認済みの文面（スクリーンショットより）:
 *   [Bazaar] Buy Order Setup! 900x Enchanted Pufferfish for 6,903,900 coins.
 *   [Bazaar] Sell Offer Setup! 198x Enchanted Pufferfish for 1,838,891 coins.
 *   [Bazaar] Cancelled! Refunded 6,903,000 coins from cancelling Buy Order!
 * キャンセルの文面には商品名が無いので、返金額と登録の数量×価格を照合して対象を決める。
 */
public final class ChatOrders {
    private static final Pattern SETUP = Pattern.compile(
            "\\[Bazaar\\] (Buy Order|Sell Offer) Setup! ([\\d,]+)x (.+?) for ([\\d,]+(?:\\.\\d+)?) coins");
    private static final Pattern CANCEL = Pattern.compile(
            "\\[Bazaar\\] Cancelled! Refunded ([\\d,]+(?:\\.\\d+)?) coins from cancelling (Buy Order|Sell Offer)");

    private ChatOrders() {
    }

    /** 注文の登録メッセージ。product は表示名（例: "Enchanted Pufferfish"）。 */
    public record Setup(boolean sell, long qty, String product, double total) {
    }

    /** キャンセルのメッセージ。refund は返金されたコイン。 */
    public record Cancel(boolean sell, double refund) {
    }

    public static Setup parseSetup(String line) {
        Matcher m = SETUP.matcher(line);
        if (!m.find()) return null;
        return new Setup(m.group(1).equals("Sell Offer"), (long) parseNum(m.group(2)), m.group(3).trim(), parseNum(m.group(4)));
    }

    public static Cancel parseCancel(String line) {
        Matcher m = CANCEL.matcher(line);
        if (!m.find()) return null;
        return new Cancel(m.group(2).equals("Sell Offer"), parseNum(m.group(1)));
    }

    /** 登録メッセージを注文一覧に反映する。同じ商品・同じ側の注文は置き換える。 */
    public static void applySetup(List<MyOrder> orders, String id, Setup s) {
        if (s.qty() <= 0) return;
        orders.removeIf(o -> o.id.equals(id) && o.sell == s.sell());
        orders.add(new MyOrder(id, s.sell(), s.total() / s.qty(), s.qty()));
    }

    /**
     * キャンセルの返金額に一番近い、同じ側の注文を1件削除する。
     * 返金額 ≈ 数量 × 価格（端数の誤差は1個あたり2コインまで許容）。見つかれば削除して true。
     */
    public static boolean applyCancel(List<MyOrder> orders, Cancel c) {
        MyOrder best = null;
        double bestDiff = Double.MAX_VALUE;
        for (MyOrder o : orders) {
            if (o.sell != c.sell()) continue;
            double total = o.qty * o.price;
            double diff = Math.abs(total - c.refund());
            if (diff <= o.qty * 2 + 1 && diff < bestDiff) {
                best = o;
                bestDiff = diff;
            }
        }
        if (best == null) return false;
        return orders.remove(best);
    }

    private static double parseNum(String s) {
        return Double.parseDouble(s.replace(",", ""));
    }
}
