package com.bazaarflip.core;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 買い注文 → 売り注文 のフリップ候補を計算して並べる。
 *
 * 1個あたり利益 = (売り注文価格 - 0.1) × (1 - 税率) - (買い注文価格 + 0.1)
 * 1時間に回せる個数 ≒ min(即売り量, 即買い量) / 168 × 取り分
 * 1時間あたり利益 = 1個あたり利益 × 回せる個数（予算で上限）
 * 予算で買える個数 = min(floor(予算 ÷ 買い注文価格), 注文数の上限 × 71,680, 個数の上限)
 * その利益（総利益） = 1個あたり利益 × 予算で買える個数
 * 買い注文が埋まる目安（日） = 予算で買える個数 ÷ (即売り量/週 ÷ 7)
 * 売り注文が売り切れる目安（日） = 予算で買える個数 ÷ (即買い量/週 ÷ 7)（NPC売りは 0）
 *   ※ 市場の即売り/即買いがすべて自分の注文に来た場合の最短の目安。実際は他の注文と取り合うので遅くなる（推定）
 *
 * モード:
 *   BAZAAR … 買い注文 → Bazaar の売り注文（従来どおり）
 *   NPC    … 買い注文 → NPC に売る。NPC売りに税金はかからず、取引量は買い注文側（即売り量）だけで決まり、
 *            売れ残り期間は対象外（N/A）。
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
        /** エンチャント本（ENCHANTMENT_～）も対象にするか。 */
        public boolean includeEnchantments = false;
        /** フリップの種類（Bazaarで売る / NPCに売る）。 */
        public FlipMode mode = FlipMode.BAZAAR;
        /** 出す注文の数の上限（1注文は最大 71,680 個）。0 = 無制限。 */
        public int maxOffers = 0;
        /** 扱う個数の上限。0 = 無制限。 */
        public long maxItems = 0;
        /** 買い注文が埋まるまでの目安の上限（日）。0以下ならフィルタなし。 */
        public double maxBuyFillDays = 0;
        /** 並べ替えの基準。 */
        public SortMode sortMode = SortMode.PROFIT_PER_HOUR;
    }

    /** フリップの種類。 */
    public enum FlipMode {
        BAZAAR, NPC;

        public FlipMode next() {
            return this == BAZAAR ? NPC : BAZAAR;
        }
    }

    /** 並べ替えの基準。 */
    public enum SortMode {
        PROFIT_PER_HOUR, TOTAL_PROFIT, PROFIT_PER_ITEM, BACKLOG, BUY_FILL, CYCLE_TIME;

        public SortMode next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    /** Bazaar の1注文あたりの最大個数。 */
    public static final long MAX_ORDER_SIZE = 71_680;

    private final Settings settings;
    private volatile Map<String, Double> npcPrices = Map.of();

    public FlipCalculator(Settings settings) {
        this.settings = settings;
    }

    public Settings settings() {
        return settings;
    }

    public void setNpcPrices(Map<String, Double> prices) {
        this.npcPrices = Map.copyOf(prices);
    }

    public Double npcPrice(String id) {
        return npcPrices.get(id);
    }

    public FlipResult evaluate(Product p) {
        return build(p, false);
    }

    /** フィルタを無視して、今の価格での見積もりを返す（お気に入りの表示用）。利益が出なくても返す。 */
    public FlipResult quote(Product p) {
        return build(p, true);
    }

    private FlipResult build(Product p, boolean quote) {
        if (!quote && !settings.includeEnchantments && p.id().startsWith("ENCHANTMENT_")) return null;
        double buy = p.topBuyOrder() + 0.1;
        if (p.topBuyOrder() <= 0 || (!quote && buy < settings.minPrice)) return null;

        boolean useNpc = settings.mode == FlipMode.NPC;
        double sell, net;
        if (useNpc) {
            Double npc = npcPrices.get(p.id());
            if (npc == null || npc <= 0) return null;
            sell = npc;
            net = npc; // NPC売りに税金はかからない
        } else {
            if (p.lowestSellOffer() <= 0) return null;
            sell = p.lowestSellOffer() - 0.1;
            net = sell * (1 - settings.taxRate);
        }
        double profitPerItem = net - buy;
        if (!quote && profitPerItem <= 0) return null;
        double marginPercent = profitPerItem / buy * 100;

        double hourlyVolume = (useNpc ? p.instaSellWeek() : Math.min(p.instaSellWeek(), p.instaBuyWeek())) / 168.0;
        if (!quote && (hourlyVolume < settings.minHourlyVolume || marginPercent < settings.minMarginPercent)) return null;

        double backlog = useNpc ? Double.NaN : p.backlogDays();
        if (!quote && !useNpc && settings.maxBacklogDays > 0 && !(backlog <= settings.maxBacklogDays)) return null;

        long cap = Long.MAX_VALUE;
        if (settings.maxOffers > 0) cap = Math.min(cap, settings.maxOffers * MAX_ORDER_SIZE);
        if (settings.maxItems > 0) cap = Math.min(cap, settings.maxItems);
        long affordable = Math.min(cap, (long) Math.floor(settings.budget / buy));
        long hourlyItems = Math.min(affordable, (long) Math.floor(hourlyVolume * settings.volumeShare));
        if (affordable <= 0 || (!quote && hourlyItems <= 0)) return null;

        double buyFill = fillDays(affordable, p.instaSellWeek());
        double sellFill = useNpc ? 0 : fillDays(affordable, p.instaBuyWeek());
        if (!quote && settings.maxBuyFillDays > 0 && !(buyFill <= settings.maxBuyFillDays)) return null;

        return new FlipResult(p, buy, sell, profitPerItem, marginPercent, hourlyVolume,
                hourlyItems, profitPerItem * hourlyItems, backlog,
                affordable, buy * affordable, profitPerItem * affordable, useNpc, buyFill, sellFill);
    }

    /** qty 個が、週 weekVolume 個のペースで約定したときにかかる日数。取引がなければ無限大。 */
    public static double fillDays(long qty, double weekVolume) {
        if (weekVolume <= 0) return Double.POSITIVE_INFINITY;
        return qty / (weekVolume / 7.0);
    }

    private Comparator<FlipResult> comparator() {
        return switch (settings.sortMode == null ? SortMode.PROFIT_PER_HOUR : settings.sortMode) {
            case TOTAL_PROFIT -> Comparator.comparingDouble(FlipResult::budgetProfit).reversed();
            case PROFIT_PER_ITEM -> Comparator.comparingDouble(FlipResult::profitPerItem).reversed();
            // 売れ残りが短い順。NPC売り（N/A）は最後
            case BACKLOG -> Comparator.comparingDouble((FlipResult r) -> Double.isNaN(r.backlogDays()) ? Double.MAX_VALUE : r.backlogDays())
                    .thenComparing(Comparator.comparingDouble(FlipResult::profitPerHour).reversed());
            // 買って売り切るまでが短い順
            case CYCLE_TIME -> Comparator.comparingDouble(FlipResult::cycleDays)
                    .thenComparing(Comparator.comparingDouble(FlipResult::profitPerHour).reversed());
            // 買い注文が早く埋まる順
            case BUY_FILL -> Comparator.comparingDouble(FlipResult::buyFillDays)
                    .thenComparing(Comparator.comparingDouble(FlipResult::profitPerHour).reversed());
            case PROFIT_PER_HOUR -> Comparator.comparingDouble(FlipResult::profitPerHour).reversed();
        };
    }

    /** 設定の並べ替え基準で上位 limit 件。 */
    public List<FlipResult> topFlips(List<Product> products, int limit) {
        return products.stream()
                .map(this::evaluate)
                .filter(r -> r != null)
                .sorted(comparator())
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
