package com.bazaarflip.core;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Hypixel の AH（/v2/skyblock/auctions）の1ページを、1件ずつ読む（全体を持たないので軽い）。
 * BIN（即決）で出ていて、まだ受け取られていないものだけ数える。
 */
public final class AuctionBins {
    private AuctionBins() {
    }

    /**
     * 1ページを読み、名前ごとの最安の BIN 価格（lowest）と BIN の件数（counts）に足す。
     * 名前は § の色の記号を除いたもの。戻り値は総ページ数（読めなければ 1）。
     */
    public static int readPage(InputStream in, Map<String, Double> lowest, Map<String, Integer> counts)
            throws IOException {
        int totalPages = 1;
        try (JsonReader r = new JsonReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            r.beginObject();
            while (r.hasNext()) {
                String key = r.nextName();
                if ("totalPages".equals(key) && r.peek() == JsonToken.NUMBER) {
                    totalPages = Math.max(1, r.nextInt());
                } else if ("auctions".equals(key) && r.peek() == JsonToken.BEGIN_ARRAY) {
                    r.beginArray();
                    while (r.hasNext()) readAuction(r, lowest, counts);
                    r.endArray();
                } else {
                    r.skipValue();
                }
            }
            r.endObject();
        }
        return totalPages;
    }

    private static void readAuction(JsonReader r, Map<String, Double> lowest, Map<String, Integer> counts)
            throws IOException {
        String name = null;
        boolean bin = false;
        boolean claimed = false;
        double price = -1;
        r.beginObject();
        while (r.hasNext()) {
            String key = r.nextName();
            if (r.peek() == JsonToken.NULL) {
                r.nextNull();
                continue;
            }
            switch (key) {
                case "item_name" -> name = r.nextString();
                case "bin" -> bin = r.nextBoolean();
                case "claimed" -> claimed = r.nextBoolean();
                case "starting_bid" -> price = r.nextDouble();
                default -> r.skipValue();
            }
        }
        r.endObject();
        if (!bin || claimed || name == null || price <= 0) return;
        String n = PlainText.strip(name).trim();
        if (n.isEmpty()) return;
        lowest.merge(n, price, Math::min);
        counts.merge(n, 1, Integer::sum);
    }
}
