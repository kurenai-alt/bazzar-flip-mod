package com.bazaarflip.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Hypixel の公開アイテム一覧（APIキー不要）から、NPCに売ったときの価格（npc_sell_price）を取得する。
 * 価格はほとんど変わらないので、取得は起動時と1時間ごとで十分。
 */
public final class NpcPriceClient {
    public static final String ENDPOINT = "https://api.hypixel.net/v2/resources/skyblock/items";

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public CompletableFuture<Map<String, Double>> fetchAsync() {
        HttpRequest req = HttpRequest.newBuilder(URI.create(ENDPOINT))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", "BazaarFlipHelper")
                .GET()
                .build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            if (res.statusCode() != 200) throw new IllegalStateException("Items API HTTP " + res.statusCode());
            return parse(res.body());
        });
    }

    /** 商品ID → NPC売値。NPCに売れないアイテムは含まない。 */
    public static Map<String, Double> parse(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        Map<String, Double> out = new HashMap<>();
        if (!root.has("items")) return out;
        for (JsonElement el : root.getAsJsonArray("items")) {
            JsonObject o = el.getAsJsonObject();
            if (!o.has("id") || !o.has("npc_sell_price")) continue;
            JsonElement price = o.get("npc_sell_price");
            if (!price.isJsonPrimitive() || !price.getAsJsonPrimitive().isNumber()) continue;
            double v = price.getAsDouble();
            if (v > 0) out.put(o.get("id").getAsString(), v);
        }
        return out;
    }
}
