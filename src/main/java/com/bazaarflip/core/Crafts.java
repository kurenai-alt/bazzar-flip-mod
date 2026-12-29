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
}
