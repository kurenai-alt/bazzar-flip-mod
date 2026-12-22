package com.bazaarflip.core;

/**
 * おすすめ度（1〜5）。品目の数字から 0〜1 の値を作り、5段階に直す。
 *
 * 見る3つの要素（それぞれ 0〜1）:
 *   利益   … 1時間あたりの利益（FULL_PROFIT_PER_HOUR 以上で満点）
 *   速さ   … 買いと売りが埋まるまでの日数の合計が短いほど高い（0 日で 1）
 *   利益率 … 1個あたりの利益率（FULL_MARGIN % 以上で満点）
 * 考え方（Mode）ごとに、この3つの重みを変える。
 * 罠・警告・市場の急変があると、値に減点（掛け算）をする。
 */
public final class Score {
    /** 1時間の利益がこれ以上なら、利益の要素は満点。 */
    public static final double FULL_PROFIT_PER_HOUR = 2_000_000;
    /** 利益率（%）がこれ以上なら、利益率の要素は満点。 */
    public static final double FULL_MARGIN = 10;

    /** 考え方。重みは 利益・速さ・利益率 の順。 */
    public enum Mode {
        BALANCED("バランス型", 0.4, 0.4, 0.2),
        PROFIT("利益重視", 0.7, 0.2, 0.1),
        SAFE("確実重視", 0.2, 0.5, 0.3);

        public final String label;
        public final double profit;
        public final double speed;
        public final double margin;

        Mode(String label, double profit, double speed, double margin) {
            this.label = label;
            this.profit = profit;
            this.speed = speed;
            this.margin = margin;
        }

        /** 設定に保存する名前（balanced / profit / safe）から考え方を返す。不明なら BALANCED。 */
        public static Mode of(String key) {
            if ("profit".equalsIgnoreCase(key)) return PROFIT;
            if ("safe".equalsIgnoreCase(key)) return SAFE;
            return BALANCED;
        }

        /** 設定に保存する名前。 */
        public String key() {
            return switch (this) {
                case PROFIT -> "profit";
                case SAFE -> "safe";
                case BALANCED -> "balanced";
            };
        }
    }

    private Score() {
    }

    /**
     * @param buyFillDays  買い注文が埋まるまでの日数の見込み（無限大・NaN は遅いものとして扱う）
     * @param sellFillDays 売り注文が埋まるまでの日数の見込み
     * @param penalty      減点の掛け率（1 で減点なし）
     * @return 0〜1
     */
    public static double value(double profitPerHour, double marginPercent, double buyFillDays, double sellFillDays,
                               Mode mode, double penalty) {
        double profit = clamp01(profitPerHour / FULL_PROFIT_PER_HOUR);
        double margin = clamp01(marginPercent / FULL_MARGIN);
        double days = Math.max(0, buyFillDays) + Math.max(0, sellFillDays);
        double speed = Double.isFinite(days) ? 1.0 / (1.0 + days * 4.0) : 0.0;
        double v = mode.profit * profit + mode.speed * speed + mode.margin * margin;
        return clamp01(v * clamp01(penalty));
    }

    /** 減点の掛け率。罠は半分、警告があれば 0.9、市場全体が急落・急騰していれば 0.8 を掛ける。 */
    public static double penalty(boolean trap, boolean warned, boolean marketMoving) {
        double p = 1.0;
        if (trap) p *= 0.5;
        else if (warned) p *= 0.9;
        if (marketMoving) p *= 0.8;
        return p;
    }

    /** 0〜1 の値を 1〜5 の星の数にする（0 より大きければ最低 1）。 */
    public static int stars(double value) {
        return Math.max(1, Math.min(5, (int) Math.ceil(value * 5 - 1e-9)));
    }

    private static double clamp01(double v) {
        if (Double.isNaN(v)) return 0;
        return Math.max(0, Math.min(1, v));
    }
}
