package com.bazaarflip.core;

import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bazaar の注文に関するチャットメッセージを読み取る。
 * 確認済みの文面（スクリーンショットより）:
 *   [Bazaar] Buy Order Setup! 900x Enchanted Pufferfish for 6,903,900 coins.
 *   [Bazaar] Sell Offer Setup! 198x Enchanted Pufferfish for 1,838,891 coins.
 *   [Bazaar] Cancelled! Refunded 6,903,000 coins from cancelling Buy Order!
 *   [Bazaar] Your Buy Order for 10x Enchanted Clay was filled!
 * キャンセルの文面には商品名が無いので、返金額と登録の数量×価格を照合して対象を決める。
 * 約定（was filled）は、その注文が全部埋まったときに出ると考えている（部分約定は出ないと推定）。
 */
public final class ChatOrders {
    private static final Pattern SETUP = Pattern.compile(
            "\\[Bazaar\\] (Buy Order|Sell Offer) Setup! ([\\d,]+)x (.+?) for ([\\d,]+(?:\\.\\d+)?) coins");
    private static final Pattern CANCEL = Pattern.compile(
            "\\[Bazaar\\] Cancelled! Refunded ([\\d,]+(?:\\.\\d+)?) coins from cancelling (Buy Order|Sell Offer)");
    private static final Pattern FILLED = Pattern.compile(
            "\\[Bazaar\\][\\s\\u00A0]*Your (Buy Order|Sell Offer) for ([\\d,]+)x (.+?)[\\s\\u00A0]+was[\\s\\u00A0]+filled");
    // 受け取り: 買いは「1x X worth 396.1 coins bought for 396.1 each!」、売りは「Claimed 457.8 coins from selling 1x X at 463.0 each!」
    private static final Pattern CLAIM_BUY = Pattern.compile(
            "\\[Bazaar\\] Claimed ([\\d,]+)x (.+?) worth [\\d,]+(?:\\.\\d+)? coins bought for ([\\d,]+(?:\\.\\d+)?) each");
    private static final Pattern CLAIM_SELL = Pattern.compile(
            "\\[Bazaar\\] Claimed ([\\d,]+(?:\\.\\d+)?) coins from selling ([\\d,]+)x (.+?) at [\\d,]+(?:\\.\\d+)? each");
    // NPC への売却: 「You sold Enchanted Cactus Green x64 for 15,360 Coins!」（コインは大文字の Coins）
    private static final Pattern NPC_SOLD = Pattern.compile(
            "You sold (.+?) x([\\d,]+) for ([\\d,]+(?:\\.\\d+)?) Coins!");
    // オークションの売却（1個ずつ）: 「You collected 7,920,000 coins from selling Master Skull - Tier 4 to [MVP++] X in an auction!」
    // 「[VIP+] X collected an auction for ...」は自分の売り手側の別の文なので対象にしない
    private static final Pattern AUCTION_SOLD = Pattern.compile(
            "You collected ([\\d,]+(?:\\.\\d+)?) coins from selling (.+?) to .+? in an auction!");
    // オークションの購入（1個）: 「You purchased God Potion for 1,699,999 coins!」（coins は小文字。NPC の Coins! とは別）
    // 「You claimed God Potion from X's auction!」は受け取りの文なので、金額を二重に数えないよう対象にしない
    private static final Pattern AUCTION_BOUGHT = Pattern.compile(
            "You purchased (.+?) for ([\\d,]+(?:\\.\\d+)?) coins!");

    private ChatOrders() {
    }

    /** 注文の登録メッセージ。product は表示名（例: "Enchanted Pufferfish"）。 */
    public record Setup(boolean sell, long qty, String product, double total) {
    }

    /** キャンセルのメッセージ。refund は返金されたコイン。 */
    public record Cancel(boolean sell, double refund) {
    }

    /** 約定のメッセージ。product は表示名。 */
    public record Filled(boolean sell, long qty, String product) {
    }

    /** 受け取りのメッセージ。amount は、売りなら受け取ったコイン、買いなら支払ったコイン（数量 × 単価）。 */
    public record Claim(boolean sell, long qty, String product, double amount) {
    }

    /**
     * チャットの商品名から、Hypixel が名前の前に付ける記号（私用領域のアイコン文字）と特殊な空白を取り除く。
     * 例: "\uE051 Flawed Peridot Gemstone" → "Flawed Peridot Gemstone"
     */
    static String cleanName(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c >= 0xE000 && c <= 0xF8FF) continue; // 私用領域（アイコン）
            sb.append(c == '\u00A0' ? ' ' : c);
        }
        return sb.toString().trim();
    }

    public static Setup parseSetup(String line) {
        Matcher m = SETUP.matcher(line);
        if (!m.find()) return null;
        return new Setup(m.group(1).equals("Sell Offer"), (long) parseNum(m.group(2)), cleanName(m.group(3)), parseNum(m.group(4)));
    }

    public static Cancel parseCancel(String line) {
        Matcher m = CANCEL.matcher(line);
        if (!m.find()) return null;
        return new Cancel(m.group(2).equals("Sell Offer"), parseNum(m.group(1)));
    }

    public static Filled parseFilled(String line) {
        Matcher m = FILLED.matcher(line);
        if (!m.find()) return null;
        return new Filled(m.group(1).equals("Sell Offer"), (long) parseNum(m.group(2)), cleanName(m.group(3)));
    }

    public static Claim parseClaim(String line) {
        Matcher b = CLAIM_BUY.matcher(line);
        if (b.find()) {
            long qty = (long) parseNum(b.group(1));
            return new Claim(false, qty, cleanName(b.group(2)), qty * parseNum(b.group(3)));
        }
        Matcher s = CLAIM_SELL.matcher(line);
        if (s.find()) {
            return new Claim(true, (long) parseNum(s.group(2)), cleanName(s.group(3)), parseNum(s.group(1)));
        }
        Matcher n = NPC_SOLD.matcher(line);
        if (n.find()) {
            return new Claim(true, (long) parseNum(n.group(2)), cleanName(n.group(1)), parseNum(n.group(3)));
        }
        Matcher a = AUCTION_SOLD.matcher(line);
        if (a.find()) {
            return new Claim(true, 1, cleanName(a.group(2)), parseNum(a.group(1)));
        }
        Matcher p = AUCTION_BOUGHT.matcher(line);
        if (p.find()) {
            return new Claim(false, 1, cleanName(p.group(1)), parseNum(p.group(2)));
        }
        return null;
    }

    /**
     * 登録メッセージを注文一覧に反映する。同じ商品・同じ側の注文は置き換える。
     *
     * @param now              登録した時刻（ミリ秒）
     * @param expectedPerHour  登録時点で見込んだ1時間あたりの約定数（不明なら 0）
     */
    public static void applySetup(List<MyOrder> orders, String id, Setup s, long now, double expectedPerHour) {
        if (s.qty() <= 0) return;
        orders.removeIf(o -> o.id.equals(id) && o.sell == s.sell());
        MyOrder o = new MyOrder(id, s.sell(), s.total() / s.qty(), s.qty());
        o.placedAt = now;
        o.expectedPerHour = expectedPerHour;
        orders.add(o);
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

    /**
     * 約定メッセージを反映する。同じ商品・同じ側の注文のうち最初に見つかったものを一覧から外し、その注文を返す。
     * 見つからなければ null。外した注文は約定の記録（FillModel）に使う。
     */
    public static MyOrder applyFilled(List<MyOrder> orders, String id, boolean sell) {
        Iterator<MyOrder> it = orders.iterator();
        while (it.hasNext()) {
            MyOrder o = it.next();
            if (o.id.equals(id) && o.sell == sell) {
                it.remove();
                return o;
            }
        }
        return null;
    }

    private static double parseNum(String s) {
        return Double.parseDouble(s.replace(",", ""));
    }
}
