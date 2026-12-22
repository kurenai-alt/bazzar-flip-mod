package com.bazaarflip.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * 市場全体が急に動いているかを見る（イベントなどで、多くの品目が一緒に動いた場合）。
 *
 * 各品目について「今の最高買い注文」が、7日間の通常の価格（中央値）から何%ずれているかを見て、
 * その中央値と、大きく動いた品目の割合で判定する。
 *   急落: 中央値が -MOVE_PERCENT 以下で、半分以上の品目が -MOVE_PERCENT 以下
 *   急騰: 中央値が +MOVE_PERCENT 以上で、半分以上の品目が +MOVE_PERCENT 以上
 * 比べられる品目が MIN_COMPARED 件未満なら判定しない（UNKNOWN）。
 *
 * 注意: 通常の価格は7日の中央値なので、本当に価格の水準が変わった場合も動いたと出ます（推定）。
 */
public final class Market {
    /** 判定に必要な、比べられた品目の件数。 */
    public static final int MIN_COMPARED = 20;
    /** 「大きく動いた」とみなす変化（%）。中央値と品目の割合の両方に使う。 */
    public static final double MOVE_PERCENT = 15;
    /** 同じ向きに動いた品目の割合の下限。 */
    public static final double SHARE = 0.5;

    public enum State { UNKNOWN, NORMAL, CRASH, PUMP }

    /** 判定の結果。medianPercent は中央値の変化（%）。downShare / upShare は大きく下がった・上がった品目の割合。 */
    public record Result(State state, int compared, double medianPercent, double downShare, double upShare) {
        public static final Result UNKNOWN = new Result(State.UNKNOWN, 0, 0, 0, 0);
    }

    private Market() {
    }

    /**
     * @param normalOf 品目IDから通常の価格を返す（記録が足りないときは null）
     */
    public static Result assess(List<Product> products, Function<String, PriceHistory.Normal> normalOf) {
        List<Double> changes = new ArrayList<>();
        for (Product p : products) {
            if (p.topBuyOrder() <= 0) continue;
            PriceHistory.Normal n = normalOf.apply(p.id());
            if (n == null || n.topBuy() <= 0) continue;
            changes.add((p.topBuyOrder() / n.topBuy() - 1) * 100);
        }
        int compared = changes.size();
        if (compared < MIN_COMPARED) return new Result(State.UNKNOWN, compared, 0, 0, 0);

        int down = 0;
        int up = 0;
        for (double c : changes) {
            if (c <= -MOVE_PERCENT) down++;
            if (c >= MOVE_PERCENT) up++;
        }
        double med = median(changes);
        double downShare = (double) down / compared;
        double upShare = (double) up / compared;
        State state = State.NORMAL;
        if (med <= -MOVE_PERCENT && downShare >= SHARE) state = State.CRASH;
        else if (med >= MOVE_PERCENT && upShare >= SHARE) state = State.PUMP;
        return new Result(state, compared, med, downShare, upShare);
    }

    /** 画面や通知に出す名前。 */
    public static String label(State s) {
        return switch (s) {
            case CRASH -> "市場全体が急落";
            case PUMP -> "市場全体が急騰";
            case NORMAL -> "市場は通常";
            case UNKNOWN -> "判定できず（比べられる品目が少ない）";
        };
    }

    private static double median(List<Double> xs) {
        List<Double> s = new ArrayList<>(xs);
        Collections.sort(s);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }
}
