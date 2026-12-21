package com.bazaarflip.core;

/**
 * 自分が出している注文（買い注文または売り注文）。Hypixel のAPIからは取れないので、ユーザーが手で登録する。
 * 1位かどうかは、市場の一番高い買い注文／一番安い売り注文と比べて判定する。
 * 同じ価格なら先着順のため「同値」と表示する（推定）。
 */
public final class MyOrder {
    public String id = "";
    /** true なら売り注文、false なら買い注文。 */
    public boolean sell;
    public double price;
    public long qty;
    /** 登録した時刻（エポック ミリ秒）。0 なら不明（手動登録の古いデータなど）。約定時間の計算に使う。 */
    public long placedAt;
    /** 登録時点で見込んでいた1時間あたりの約定数（FlipCalculator.sideRate、補正前）。0 なら不明。 */
    public double expectedPerHour;

    public MyOrder() {
    }

    public MyOrder(String id, boolean sell, double price, long qty) {
        this.id = id;
        this.sell = sell;
        this.price = price;
        this.qty = qty;
    }

    public enum Status { FIRST, TIED, BEHIND, NONE }

    public Status status(Product p) {
        if (p == null) return Status.NONE;
        if (!sell) {
            double top = p.topBuyOrder();
            if (top <= 0) return Status.NONE;
            if (price > top + 1e-9) return Status.FIRST;
            if (Math.abs(price - top) < 1e-9) return Status.TIED;
            return Status.BEHIND;
        } else {
            double low = p.lowestSellOffer();
            if (low <= 0) return Status.NONE;
            if (price < low - 1e-9) return Status.FIRST;
            if (Math.abs(price - low) < 1e-9) return Status.TIED;
            return Status.BEHIND;
        }
    }

    /** 1位になるための価格（買いは一番高い買い注文+0.1、売りは一番安い売り注文-0.1）。 */
    public double firstPrice(Product p) {
        return sell ? p.lowestSellOffer() - 0.1 : p.topBuyOrder() + 0.1;
    }

    /** 表示用の状態。例: "1位", "同値(先着順)", "負け 1位まで+0.3", "データなし"。 */
    public String statusText(Product p) {
        return switch (status(p)) {
            case FIRST -> "1位";
            case TIED -> "同値(先着順)";
            case BEHIND -> "負け 1位まで" + (sell ? "-" : "+") + FlipResult.coins(Math.abs(firstPrice(p) - price));
            case NONE -> "データなし";
        };
    }
}
