package com.bazaarflip.core;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1段のクラフト（材料を Bazaar で買い、完成品を Bazaar で売る）の利益計算。
 *
 * 価格と出来高の考え方は FlipCalculator と同じにする:
 *   材料は買い注文の値段（topBuy + 0.1）で買い、完成品は売り注文の値段（lowestSell − 0.1）で売る。
 *   売りに税（既定 1.25%）がかかる。1時間に動ける量は、売買の週の量の少ない方 ÷ 168 で決める。
 * レシピの表は tools/gen_crafts.py で作って同梱する（データは NotEnoughUpdates-REPO、MIT ライセンス）。
 */
public final class Crafts {
    private static final Gson GSON = new Gson();

    /** 1つのレシピ。Gson で読むため public。count は1回のクラフトでできる個数。 */
    public static final class Recipe {
        public String output = "";
        public int count = 1;
        public Map<String, Integer> ingredients = new HashMap<>();
        /** 完成品の売り先: "bazaar"（売り注文）か "ah"（AH の BIN）。 */
        public String sell = "bazaar";
        /** 完成品の表示名（AH の照合に使う）。 */
        public String outputName = "";

        public Recipe() {
        }

        public Recipe(String output, int count, Map<String, Integer> ingredients) {
            this.output = output;
            this.count = count;
            this.ingredients = ingredients;
        }
    }

    /**
     * 1レシピの見積もり。
     * cost/revenue/profitPerCraft は1回のクラフトあたり（コイン）。craftsPerHour は1時間にできる回数。
     */
    public record Result(Recipe recipe, double cost, double revenue, double profitPerCraft,
                         double marginPercent, double craftsPerHour, double profitPerHour) {
    }

    private Crafts() {
    }

    /** レシピの表（JSON）を読む。 */
    public static List<Recipe> parse(String json) {
        List<Recipe> list = GSON.fromJson(json, new TypeToken<List<Recipe>>() {
        }.getType());
        return list == null ? List.of() : list;
    }

    /** 1時間に動ける量（個）。売買のうち少ない方の週の量を 168 時間で割る。 */
    static double hourly(Product p) {
        return Math.min(p.instaSellWeek(), p.instaBuyWeek()) / 168.0;
    }

    /**
     * 1レシピを見積もる。材料か完成品の価格がなければ null。
     * 利益が出ないものも返す（呼び出し側で絞り込む）。
     */
    public static Result evaluate(Recipe r, Map<String, Product> products, double taxRate) {
        Product out = products.get(r.output);
        if (out == null || out.lowestSellOffer() <= 0 || r.count <= 0) return null;
        if (r.ingredients.isEmpty()) return null;

        double cost = 0;
        double craftsPerHour = hourly(out) / r.count;
        for (Map.Entry<String, Integer> e : r.ingredients.entrySet()) {
            Product p = products.get(e.getKey());
            if (p == null || p.topBuyOrder() <= 0 || e.getValue() <= 0) return null;
            cost += (p.topBuyOrder() + 0.1) * e.getValue();
            craftsPerHour = Math.min(craftsPerHour, hourly(p) / e.getValue());
        }
        double sell = out.lowestSellOffer() - 0.1;
        double revenue = sell * r.count * (1 - taxRate);
        double profit = revenue - cost;
        double margin = cost > 0 ? profit / cost * 100 : Double.NaN;
        return new Result(r, cost, revenue, profit, margin, craftsPerHour, profit * craftsPerHour);
    }

    /**
     * 見積もりを並べる。利益率が minMarginPercent 以上で、利益が出て、1時間に動ける量が 0 より大きいものだけ。
     * 同じ完成品に複数のレシピがあるときは、1時間の利益が最も大きいものを残す。
     */
    public static List<Result> ranked(List<Recipe> recipes, Map<String, Product> products, double taxRate,
                                      double minMarginPercent) {
        Map<String, Result> best = new HashMap<>();
        for (Recipe r : recipes) {
            Result res = evaluate(r, products, taxRate);
            if (res == null || res.profitPerCraft() <= 0 || !(res.craftsPerHour() > 0)) continue;
            if (!(res.marginPercent() >= minMarginPercent)) continue;
            Result cur = best.get(r.output);
            if (cur == null || res.profitPerHour() > cur.profitPerHour()) best.put(r.output, res);
        }
        List<Result> list = new ArrayList<>(best.values());
        list.sort(Comparator.comparingDouble(Result::profitPerHour).reversed());
        return list;
    }

    /**
     * AH に出すときの見積もり（1個ずつ BIN で出すと仮定）。
     * listPrice は最安 BIN の 1 コイン下。netPerItem は出品の手数料と税を引いた、1個あたりの受け取り。
     */
    public record AhResult(Recipe recipe, double cost, double lowestBin, double listPrice, double netPerItem,
                           double profitPerCraft, double marginPercent, int listings) {
    }

    /** AH の出品の手数料（出品時。BIN は価格で 1% / 2% / 2.5%）。 */
    static double listingFeeRate(double price) {
        if (price > 100_000_000) return 0.025;
        if (price >= 10_000_000) return 0.02;
        return 0.01;
    }

    /** AH で売って受け取る、1個あたりの額（出品の手数料と税を引いた後）。税は 1%、ただし受け取りが 100 万を下回らない範囲。 */
    static double ahNetPerItem(double list) {
        double fee = list * listingFeeRate(list);
        double tax = Math.max(0, Math.min(list * 0.01, list - 1_000_000));
        return list - fee - tax;
    }

    /** 1レシピを AH で売るとして見積もる。AH の価格がなければ null。材料は Bazaar の買い注文の値段。 */
    public static AhResult evaluateAh(Recipe r, Map<String, Product> products, Map<String, Double> ahLowest,
                                      Map<String, Integer> ahCounts) {
        if (r.outputName == null || r.outputName.isEmpty() || r.count <= 0 || r.ingredients.isEmpty()) return null;
        Double low = ahLowest.get(r.outputName);
        if (low == null || low <= 1) return null;
        double list = low - 1;
        double cost = 0;
        for (Map.Entry<String, Integer> e : r.ingredients.entrySet()) {
            Product p = products.get(e.getKey());
            if (p == null || p.topBuyOrder() <= 0 || e.getValue() <= 0) return null;
            cost += (p.topBuyOrder() + 0.1) * e.getValue();
        }
        double perItem = ahNetPerItem(list);
        double profit = perItem * r.count - cost;
        double margin = cost > 0 ? profit / cost * 100 : Double.NaN;
        return new AhResult(r, cost, low, list, perItem, profit, margin, ahCounts.getOrDefault(r.outputName, 0));
    }

    /**
     * AH へのクラフトを並べる。sell が "ah" のレシピだけを見る。利益率が minMarginPercent 以上で、利益が出るものだけ。
     * 同じ完成品に複数のレシピがあるときは、1回の利益が最も大きいものを残す。
     */
    public static List<AhResult> rankedAh(List<Recipe> recipes, Map<String, Product> products,
                                          Map<String, Double> ahLowest, Map<String, Integer> ahCounts,
                                          double minMarginPercent) {
        Map<String, AhResult> best = new HashMap<>();
        for (Recipe r : recipes) {
            if (!"ah".equals(r.sell)) continue;
            AhResult res = evaluateAh(r, products, ahLowest, ahCounts);
            if (res == null || !(res.profitPerCraft() > 0) || !(res.marginPercent() >= minMarginPercent)) continue;
            AhResult cur = best.get(r.outputName);
            if (cur == null || res.profitPerCraft() > cur.profitPerCraft()) best.put(r.outputName, res);
        }
        List<AhResult> list = new ArrayList<>(best.values());
        list.sort(Comparator.comparingDouble(AhResult::profitPerCraft).reversed());
        return list;
    }
}
