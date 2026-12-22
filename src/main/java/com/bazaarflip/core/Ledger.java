package com.bazaarflip.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 受け取り（Claimed）の記録から、期間ごとの売上・仕入れを集計する。
 *
 * 売りの金額は受け取ったコイン（税が引かれたあとの額）、買いの金額は支払ったコイン（数量 × 単価）。
 * 集計は「期間に受け取った分」の単純な足し引きなので、前の日に買って今日売った品物も入る。
 * そのため、差引は実際の利益ではなく、期間の現金の増減（推定）として見てください。
 */
public final class Ledger {
    /** 記録を残す期間（ミリ秒）。これより古いものは捨てる。 */
    public static final long KEEP_MS = 30L * 24 * 60 * 60_000;
    /** 1日（ミリ秒）。 */
    public static final long DAY_MS = 24L * 60 * 60_000;

    /** 1件の記録。Gson で保存するため public。 */
    public static final class Entry {
        public long time;
        public boolean sell;
        public String id = "";
        public long qty;
        public double amount;

        public Entry() {
        }

        public Entry(long time, boolean sell, String id, long qty, double amount) {
            this.time = time;
            this.sell = sell;
            this.id = id;
            this.qty = qty;
            this.amount = amount;
        }
    }

    /** 集計の結果。byProduct は商品ID → {売上, 仕入れ, 売った数, 買った数}。 */
    public static final class Summary {
        public double sales;
        public double cost;
        public long soldQty;
        public long boughtQty;
        public final Map<String, double[]> byProduct = new TreeMap<>();

        /** 売上から仕入れを引いた額（期間の現金の増減の推定）。 */
        public double net() {
            return sales - cost;
        }
    }

    private Ledger() {
    }

    /** 記録を追加し、KEEP_MS より古いものを捨てる。数量か金額が 0 以下なら何もしない。 */
    public static void add(List<Entry> log, long now, boolean sell, String id, long qty, double amount) {
        if (qty <= 0 || amount <= 0) return;
        log.add(new Entry(now, sell, id, qty, amount));
        log.removeIf(e -> now - e.time > KEEP_MS);
    }

    /** 今日の始まり（ローカル時間の 0 時）のミリ秒。 */
    public static long dayStart(long now) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        return today.atStartOfDay(zone).toInstant().toEpochMilli();
    }

    /** 時刻のローカルの日付を「M/d」で返す（表示用）。 */
    public static String dayLabel(long time) {
        LocalDate d = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate();
        return d.getMonthValue() + "/" + d.getDayOfMonth();
    }

    /** from 以上、to 未満の記録を集計する。 */
    public static Summary summary(List<Entry> log, long from, long to) {
        Summary s = new Summary();
        for (Entry e : log) {
            if (e.time < from || e.time >= to) continue;
            double[] p = s.byProduct.computeIfAbsent(e.id, k -> new double[4]);
            if (e.sell) {
                s.sales += e.amount;
                s.soldQty += e.qty;
                p[0] += e.amount;
                p[2] += e.qty;
            } else {
                s.cost += e.amount;
                s.boughtQty += e.qty;
                p[1] += e.amount;
                p[3] += e.qty;
            }
        }
        return s;
    }
}
