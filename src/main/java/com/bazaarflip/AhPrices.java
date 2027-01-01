package com.bazaarflip;

import com.bazaarflip.core.AuctionBins;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * AH の BIN（即決）の最安値を、数分ごとに全ページ読んで更新する。
 * 1ページは約 2MB、全体で約 44 ページ。別スレッドで行うので、ゲームの画面は止まらない。
 * 取得に失敗したら、前の値を使い続ける。
 */
public final class AhPrices {
    private static final String ENDPOINT = "https://api.hypixel.net/v2/skyblock/auctions?page=";
    private static final long INTERVAL_MINUTES = 5;
    private static final long PAGE_GAP_MS = 150;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "bazaarflip-ah");
        t.setDaemon(true);
        return t;
    });
    private volatile Map<String, Double> lowest = Map.of();
    private volatile Map<String, Integer> counts = Map.of();
    private volatile long updatedAt = 0;

    public void start() {
        exec.scheduleWithFixedDelay(this::scan, 0, INTERVAL_MINUTES, TimeUnit.MINUTES);
    }

    /** 名前 → 最安の BIN 価格。 */
    public Map<String, Double> lowest() {
        return lowest;
    }

    /** 名前 → BIN の件数。 */
    public Map<String, Integer> counts() {
        return counts;
    }

    /** 最後に全ページを読めた時刻（ミリ秒）。まだなら 0。 */
    public long updatedAt() {
        return updatedAt;
    }

    private void scan() {
        try {
            Map<String, Double> low = new HashMap<>();
            Map<String, Integer> cnt = new HashMap<>();
            int pages = 1;
            for (int page = 0; page < pages; page++) {
                HttpRequest req = HttpRequest.newBuilder(URI.create(ENDPOINT + page))
                        .timeout(Duration.ofSeconds(30))
                        .header("User-Agent", "BazaarFlipHelper")
                        .build();
                HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
                if (res.statusCode() != 200) {
                    res.body().close();
                    BazaarFlipClient.LOGGER.warn("AH の取得に失敗しました（ページ {}、応答 {}）", page, res.statusCode());
                    return;
                }
                try (InputStream in = res.body()) {
                    pages = AuctionBins.readPage(in, low, cnt);
                }
                Thread.sleep(PAGE_GAP_MS);
            }
            lowest = low;
            counts = cnt;
            updatedAt = System.currentTimeMillis();
            BazaarFlipClient.LOGGER.info("AH の BIN を更新しました（{} 品目）", low.size());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            BazaarFlipClient.LOGGER.warn("AH の取得に失敗しました: {}", e.toString());
        }
    }
}
