package com.bazaarflip.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Hypixel の公開 Bazaar API（APIキー不要）から全商品の価格を取得する。
 *
 * 注意: API の名前は直感と逆。
 *   sell_summary = 「買い注文」の一覧（即売りしたときに売れる値段。高い順）
 *   buy_summary  = 「売り注文」の一覧（即買いしたときに払う値段。安い順）
 */
public final class BazaarClient {
    public static final String ENDPOINT = "https://api.hypixel.net/v2/skyblock/bazaar";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /** 取得結果。lastUpdated は Hypixel 側でデータが更新された時刻（ミリ秒）。 */
    public record Snapshot(long lastUpdated, List<Product> products) {}

    /** 非同期で取得する（ゲームのメインスレッドを止めないため）。 */
    public CompletableFuture<Snapshot> fetchAsync() {
        HttpRequest req = HttpRequest.newBuilder(URI.create(ENDPOINT))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", "BazaarFlipHelper")
                .GET()
                .build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .thenApply(res -> {
                    if (res.statusCode() != 200) {
                        throw new IllegalStateException("Bazaar API HTTP " + res.statusCode());
                    }
                    return parse(res.body());
                });
    }

    public Snapshot fetch() throws IOException, InterruptedException {
        try {
            return fetchAsync().join();
        } catch (java.util.concurrent.CompletionException e) {
            if (e.getCause() instanceof IOException io) throw io;
            throw e;
        }
    }

    public static Snapshot parse(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (!root.has("success") || !root.get("success").getAsBoolean()) {
            throw new IllegalStateException("Bazaar API returned success=false");
        }
        JsonObject products = root.getAsJsonObject("products");
        List<Product> out = new ArrayList<>(products.size());
        for (Map.Entry<String, JsonElement> e : products.entrySet()) {
            JsonObject p = e.getValue().getAsJsonObject();
            JsonObject qs = p.getAsJsonObject("quick_status");
            JsonArray buyOrdersList = p.getAsJsonArray("sell_summary");  // 買い注文（高い順）
            JsonArray sellOffersList = p.getAsJsonArray("buy_summary");  // 売り注文（安い順）
            out.add(new Product(
                    e.getKey(),
                    topPrice(buyOrdersList),
                    topPrice(sellOffersList),
                    num(qs, "sellMovingWeek"),
                    num(qs, "buyMovingWeek"),
                    (int) num(qs, "buyOrders"),
                    (int) num(qs, "sellOrders"),
                    totalAmount(buyOrdersList),
                    qs != null && qs.has("sellVolume") ? num(qs, "sellVolume") : -1,
                    topAmount(buyOrdersList),
                    topAmount(sellOffersList),
                    secondPrice(sellOffersList)
            ));
        }
        long lastUpdated = root.has("lastUpdated") ? root.get("lastUpdated").getAsLong() : System.currentTimeMillis();
        return new Snapshot(lastUpdated, out);
    }

    private static double topPrice(JsonArray arr) {
        if (arr == null || arr.isEmpty()) return 0;
        return arr.get(0).getAsJsonObject().get("pricePerUnit").getAsDouble();
    }

    /** 2番目の価格帯の単価。無ければ 0。 */
    private static double secondPrice(JsonArray arr) {
        if (arr == null || arr.size() < 2) return 0;
        return arr.get(1).getAsJsonObject().get("pricePerUnit").getAsDouble();
    }

    /** 一番上の価格帯にある数量。無ければ 0。 */
    private static double topAmount(JsonArray arr) {
        if (arr == null || arr.isEmpty()) return 0;
        JsonObject o = arr.get(0).getAsJsonObject();
        return o.has("amount") ? o.get("amount").getAsDouble() : 0;
    }

    /** 注文一覧の amount 合計。一覧そのものが無いときは -1（呼び出し側で sellVolume を使う）。 */
    private static double totalAmount(JsonArray arr) {
        if (arr == null) return -1;
        double sum = 0;
        for (JsonElement el : arr) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("amount")) sum += o.get("amount").getAsDouble();
        }
        return sum;
    }

    private static double num(JsonObject o, String key) {
        return o != null && o.has(key) ? o.get(key).getAsDouble() : 0;
    }
}
