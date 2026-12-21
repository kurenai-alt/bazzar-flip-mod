package com.bazaarflip;

import com.bazaarflip.core.BazaarClient;
import com.bazaarflip.core.FlipCalculator;
import com.bazaarflip.core.FlipResult;
import com.bazaarflip.core.NpcPriceClient;
import com.bazaarflip.core.OrderWatch;
import com.bazaarflip.core.Product;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bazaar データを定期的に（初期値20秒ごと）裏で取得し、最新のフリップ候補を保持する。 */
public final class FlipTracker {
    private final BazaarClient client = new BazaarClient();
    private final FlipConfig config;
    private final FlipCalculator calculator;
    private final AtomicBoolean fetching = new AtomicBoolean(false);
    private final NpcPriceClient npcClient = new NpcPriceClient();
    private final AtomicBoolean fetchingNpc = new AtomicBoolean(false);
    private volatile long npcLoadedMillis = 0;

    private volatile List<Product> products = List.of();
    private volatile List<FlipResult> top = List.of();
    private volatile long lastUpdateMillis = 0;
    private final OrderWatch orderWatch = new OrderWatch();
    /** 取得スレッドから届いた通知。tick（メインスレッド）で流す。 */
    private final ConcurrentLinkedQueue<String> notices = new ConcurrentLinkedQueue<>();
    private volatile Consumer<String> notifier;
    private volatile String lastError = null;
    private int ticksUntilRefresh = 0;

    public FlipTracker(FlipConfig config) {
        this.config = config;
        this.calculator = new FlipCalculator(config.calc);
    }

    /** 毎tick呼ばれる。refreshSeconds ごとに取得する。 */
    public void tick() {
        Consumer<String> n = notifier;
        String msg;
        while (n != null && (msg = notices.poll()) != null) n.accept(msg);
        if (--ticksUntilRefresh <= 0) {
            ticksUntilRefresh = Math.max(10, config.refreshSeconds) * 20;
            refresh();
        }
    }

    /** 裏スレッドで取得を開始する。すでに取得中なら何もしない。 */
    public boolean refresh() {
        refreshNpcPricesIfStale();
        if (!fetching.compareAndSet(false, true)) return false;
        client.fetchAsync().whenComplete((snap, err) -> {
            try {
                if (err != null) {
                    lastError = String.valueOf(err.getCause() != null ? err.getCause().getMessage() : err.getMessage());
                    BazaarFlipClient.LOGGER.warn("Bazaarデータの取得に失敗しました", err);
                } else {
                    lastError = null;
                    // Hypixel 側のデータが新しくなったときだけ計算し直す
                    if (snap.lastUpdated() != lastUpdateMillis) {
                        products = snap.products();
                        lastUpdateMillis = snap.lastUpdated();
                        recompute();
                        checkMyOrders();
                    }
                }
            } finally {
                fetching.set(false);
            }
        });
        return true;
    }

    /** NPC価格は起動時と1時間ごとに取得する（失敗したら次の更新で再試行）。 */
    private void refreshNpcPricesIfStale() {
        if (System.currentTimeMillis() - npcLoadedMillis < 60 * 60 * 1000L) return;
        if (!fetchingNpc.compareAndSet(false, true)) return;
        npcClient.fetchAsync().whenComplete((prices, err) -> {
            try {
                if (err != null) {
                    BazaarFlipClient.LOGGER.warn("NPC価格の取得に失敗しました", err);
                } else {
                    calculator.setNpcPrices(prices);
                    npcLoadedMillis = System.currentTimeMillis();
                    recompute();
                }
            } finally {
                fetchingNpc.set(false);
            }
        });
    }

    public Double npcPrice(String id) {
        return calculator.npcPrice(id);
    }

    /** 自分の注文が抜かれていないか調べ、通知を積む（設定で切れる）。 */
    private void checkMyOrders() {
        if (!config.notifyOutbid || config.myOrders.isEmpty()) return;
        Map<String, Product> byId = new HashMap<>();
        for (Product p : products) byId.put(p.id(), p);
        notices.addAll(orderWatch.check(config.myOrders, byId));
    }

    public void setNotifier(Consumer<String> notifier) {
        this.notifier = notifier;
    }

    /** 設定変更後に、取得済みデータで計算し直す。 */
    public void recompute() {
        top = calculator.topFlips(products, 50);
    }

    public List<FlipResult> top(int n) {
        List<FlipResult> t = top;
        return t.subList(0, Math.min(n, t.size()));
    }

    public FlipResult find(String id) {
        return calculator.find(products, id);
    }

    /** フィルタを無視した今の見積もり（お気に入り表示用）。 */
    public FlipResult quote(String id) {
        Product p = product(id);
        return p == null ? null : calculator.quote(p);
    }

    public Product product(String id) {
        String want = com.bazaarflip.core.Aliases.resolve(id);
        for (Product p : products) if (p.id().equalsIgnoreCase(want)) return p;
        return null;
    }

    public List<Product> products() { return products; }
    public boolean hasData() { return lastUpdateMillis > 0; }
    public boolean isFetching() { return fetching.get(); }
    public String lastError() { return lastError; }

    public long secondsSinceUpdate() {
        return lastUpdateMillis == 0 ? -1 : (System.currentTimeMillis() - lastUpdateMillis) / 1000;
    }
}
