package com.bazaarflip.core;

/**
 * 自分で保存する設定テンプレート。フィルタと並べ替えだけを持つ（予算・税率・モード・注文上限などは含めない）。
 * Gson で保存するため、フィールドは public にしている。
 */
public final class FilterSet {
    public double maxBuyFillDays;
    public double maxBacklogDays;
    public double minHourlyVolume;
    public double minMarginPercent;
    public double minPrice;
    public double volumeShare;
    public FlipCalculator.SortMode sortMode = FlipCalculator.SortMode.PROFIT_PER_HOUR;

    public static FilterSet from(FlipCalculator.Settings s) {
        FilterSet f = new FilterSet();
        f.maxBuyFillDays = s.maxBuyFillDays;
        f.maxBacklogDays = s.maxBacklogDays;
        f.minHourlyVolume = s.minHourlyVolume;
        f.minMarginPercent = s.minMarginPercent;
        f.minPrice = s.minPrice;
        f.volumeShare = s.volumeShare;
        f.sortMode = s.sortMode;
        return f;
    }

    public void applyTo(FlipCalculator.Settings s) {
        s.maxBuyFillDays = maxBuyFillDays;
        s.maxBacklogDays = maxBacklogDays;
        s.minHourlyVolume = minHourlyVolume;
        s.minMarginPercent = minMarginPercent;
        s.minPrice = minPrice;
        s.volumeShare = volumeShare;
        s.sortMode = sortMode == null ? FlipCalculator.SortMode.PROFIT_PER_HOUR : sortMode;
    }
}
