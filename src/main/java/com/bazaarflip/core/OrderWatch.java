package com.bazaarflip.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 自分の注文の状態が「1位 → 抜かれた」に変わったことを検出する。
 * 直前の状態を覚えておき、1位から下がったときだけ知らせる（最初の状態は比べない）。
 */
public final class OrderWatch {
    private final Map<String, MyOrder.Status> last = new HashMap<>();

    /** 抜かれた・同値になったメッセージを返す。byId は商品ID → 最新の価格。 */
    public List<String> check(List<MyOrder> orders, Map<String, Product> byId) {
        List<String> out = new ArrayList<>();
        for (MyOrder o : orders) {
            Product p = byId.get(o.id);
            if (p == null) continue;
            String key = OrderSync.key(o.id, o.sell);
            MyOrder.Status now = o.status(p);
            MyOrder.Status prev = last.put(key, now);
            if (prev != MyOrder.Status.FIRST) continue;
            String side = o.sell ? "売り" : "買い";
            if (now == MyOrder.Status.BEHIND) {
                out.add(side + "注文が抜かれました: " + p.displayName() + " … " + o.statusText(p));
            } else if (now == MyOrder.Status.TIED) {
                out.add(side + "注文が同値になりました: " + p.displayName() + "（先着順です）");
            }
        }
        return out;
    }
}
