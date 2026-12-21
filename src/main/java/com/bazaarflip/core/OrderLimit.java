package com.bazaarflip.core;

import java.util.List;

/**
 * Bazaar の1日の注文上限（既定 150 億コイン）の使用量の推定。
 *
 * Hypixel からは使用量を取れないので、この mod が記録した注文の金額（単価 × 個数）を24時間ぶん足す。
 * キャンセルでは減らさない（推定。ゲーム内の表示と比べて確認してください）。
 */
public final class OrderLimit {
    /** 集計する期間（ミリ秒）。 */
    public static final long WINDOW_MS = 24L * 60 * 60_000;
    /** 既定の上限（コイン）。 */
    public static final double DEFAULT_LIMIT = 15_000_000_000.0;

    /** 1件の記録（登録した時刻と金額）。Gson で保存するため public。 */
    public static final class Entry {
        public long time;
        public double value;

        public Entry() {
        }

        public Entry(long time, double value) {
            this.time = time;
            this.value = value;
        }
    }

    private OrderLimit() {
    }

    /** 記録を追加し、24時間より古いものを捨てる。金額が 0 以下なら何もしない。 */
    public static void add(List<Entry> log, long now, double value) {
        if (value <= 0) return;
        log.add(new Entry(now, value));
        prune(log, now);
    }

    /** 24時間より古い記録を捨てる。 */
    public static void prune(List<Entry> log, long now) {
        log.removeIf(e -> now - e.time > WINDOW_MS);
    }

    /** 直近24時間の使用量（コイン）。 */
    public static double usage(List<Entry> log, long now) {
        double sum = 0;
        for (Entry e : log) {
            if (now - e.time <= WINDOW_MS) sum += e.value;
        }
        return sum;
    }

    /** 使用量の割合（%）。上限が 0 以下なら 0。 */
    public static double percent(double usage, double limit) {
        return limit <= 0 ? 0 : usage / limit * 100;
    }
}
