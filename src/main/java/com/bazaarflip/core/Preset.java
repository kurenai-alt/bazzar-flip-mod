package com.bazaarflip.core;

/**
 * 設定のテンプレート。フィルタと並べ替えだけを決め打ちする。
 * 予算・税率・モード・エンチャント本・注文数/個数の上限・取り分・HUD・更新間隔は変えない。
 */
public enum Preset {
    /**
     * 短時間で金策する用。買い注文がすぐ埋まり、売れ残りが短い品目だけ。
     * 1時間あたり利益の順。
     */
    SHORT("短時間",
            "1時間あたり利益の順。買い注文が1時間以内に埋まる品目、売れ残り12時間以内、利益率2%以上、取引量300/時以上",
            s -> {
                s.sortMode = FlipCalculator.SortMode.PROFIT_PER_HOUR;
                s.maxBuyFillDays = 1.0 / 24;
                s.maxBacklogDays = 0.5;
                s.minHourlyVolume = 300;
                s.minMarginPercent = 2.0;
            }),
    /**
     * 席を空ける長時間用。多少遅くても、1回の総利益が大きい品目。
     * 総利益の順。買い埋まりの制限なし、売れ残り3日以内、利益率5%以上。
     */
    LONG("長時間",
            "総利益の順。買い埋まりの制限なし、売れ残り3日以内、利益率5%以上、取引量50/時以上",
            s -> {
                s.sortMode = FlipCalculator.SortMode.TOTAL_PROFIT;
                s.maxBuyFillDays = 0;
                s.maxBacklogDays = 3.0;
                s.minHourlyVolume = 50;
                s.minMarginPercent = 5.0;
            });

    private final String label;
    private final String description;
    private final java.util.function.Consumer<FlipCalculator.Settings> apply;

    Preset(String label, String description, java.util.function.Consumer<FlipCalculator.Settings> apply) {
        this.label = label;
        this.description = description;
        this.apply = apply;
    }

    public String label() { return label; }

    public String description() { return description; }

    /** テンプレートの値を settings に書き込む。予算などテンプレートに含まない項目は変えない。 */
    public void applyTo(FlipCalculator.Settings settings) {
        apply.accept(settings);
    }
}
