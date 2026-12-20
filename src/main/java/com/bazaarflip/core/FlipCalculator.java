package com.bazaarflip.core;

import java.util.Comparator;
import java.util.List;

/**
 * 買い注文 → 売り注文 のフリップ候補を計算して並べる。
 *
 * 1個あたり利益 = (売り注文価格 - 0.1) × (1 - 税率) - (買い注文価格 + 0.1)
 * 1時間に回せる個数 ≒ min(即売り量, 即買い量) / 168 × 取り分
 * 1時間あたり利益 = 1個あたり利益 × 回せる個数（予算で上限）
 * 予算で買える個数 = floor(予算 ÷ 買い注文価格)、その利益 = 1個あたり利益 × 予算で買える個数
 */
public final class FlipCalculator {

    public static final class Settings {
        /** Bazaar税。基本1.25%。Bazaar Flipperアカウント強化で最大1%まで下がる。 */
        public double taxRate = 0.0125;
        /** 1回のフリップに使う最大コイン。 */
        public double budget = 10_000_000;
        /** 1週間の約定量のうち自分が取れると見込む割合（競争相手がいるので控えめに）。 */
        public double volumeShare = 0.05;
        /** これより1時間あたりの取引量が少ない品目は除外。 */
        public double minHourlyVolume = 100;
        /** これより利益率が低い品目は除外。 */
        public double minMarginPercent = 1.0;
        /** 買い価格の下限（極端に安い品目の誤差を除外）。 */
        public double minPrice = 1.0;
        /** sales backlog（売れ残り日数）の上限。これより大きい品目は除外。0以下ならフィルタなし。 */
        public double maxBacklogDays = 3.0;
    }

    private final Settings settings;

    public FlipCalculator(Settings settings) {
        this.settings = settings;
    }

    public Settings settings() {
        return settings;
    }

    public FlipResult evaluate(Product p) {
        double buy = p.topBuyOrder() + 0.1;
        double sell = p.lowestSellOffer() - 0.1;
        if (p.topBuyOrder() <= 0 || p.lowestSellOffer() <= 0 || buy < settings.minPrice) return null;

        double profitPerItem = sell * (1 - settings.taxRate) - buy;
        if (profitPerItem <= 0) return null;
        double marginPercent = profitPerItem / buy * 100;

        double hourlyVolume = Math.min(p.instaSellWeek(), p.instaBuyWeek()) / 168.0;
        if (hourlyVolume < settings.minHourlyVolume || marginPercent < settings.minMarginPercent) return null;

        double backlog = p.backlogDays();
        if (settings.maxBacklogDays > 0 && !(backlog <= settings.maxBacklogDays)) return null;

        long affordable = (long) Math.floor(settings.budget / buy);
        long hourlyItems = Math.min(affordable, (long) Math.floor(hourlyVolume * settings.volumeShare));
        if (hourlyItems <= 0) return null;

        return new FlipResult(p, buy, sell, profitPerItem, marginPercent, hourlyVolume,
                hourlyItems, profitPerItem * hourlyItems, backlog,
                affordable, buy * affordable, profitPerItem * affordable);
    }

    /** 1時間あたり利益が大きい順に上位 limit 件。 */
    public List<FlipResult> topFlips(List<Product> products, int limit) {
        return products.stream()
                .map(this::evaluate)
                .filter(r -> r != null)
                .sorted(Comparator.comparingDouble(FlipResult::profitPerHour).reversed())
                .limit(limit)
                .toList();
    }

    public FlipResult find(List<Product> products, String id) {
        for (Product p : products) {
            if (p.id().equalsIgnoreCase(id)) return evaluate(p);
        }
        return null;
    }
}
