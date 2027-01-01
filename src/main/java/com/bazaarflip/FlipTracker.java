package com.bazaarflip;

import com.bazaarflip.core.BazaarClient;
import com.bazaarflip.core.FillModel;
import com.bazaarflip.core.MyOrder;
import com.bazaarflip.core.PriceHistory;
import com.bazaarflip.core.Warnings;
import com.bazaarflip.core.FlipCalculator;
import com.bazaarflip.core.FlipResult;
import com.bazaarflip.core.Market;
import com.bazaarflip.core.NpcPriceClient;
import com.bazaarflip.core.OrderWatch;
import com.bazaarflip.core.Product;
import com.bazaarflip.core.Crafts;
import com.bazaarflip.core.Score;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

import java.util.List;
import java.util.Locale;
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
    /** 同梱のクラフト表（1段）。tools/gen_crafts.py で作る。 */
    private static final List<Crafts.Recipe> CRAFT_RECIPES = loadCraftRecipes();
    private volatile List<FlipResult> top = List.of();
    private volatile long lastUpdateMillis = 0;
    private final OrderWatch orderWatch = new OrderWatch();
    /** 価格の履歴（直近60分は約20秒ごと、7日間は5分ごと）。保存先は config/bazaarflip-history.csv。 */
    private final PriceHistory history = new PriceHistory(FabricLoader.getInstance().getConfigDir().resolve("bazaarflip-history.csv"));
    /** 品目ID → 警告（上位の品目だけ。recompute で更新する）。 */
    private volatile Map<String, List<Warnings.Warning>> warnings = Map.of();
    /** 取得スレッドから届いた通知。tick（メインスレッド）で流す。 */
    private final ConcurrentLinkedQueue<String> notices = new ConcurrentLinkedQueue<>();
    private volatile Consumer<String> notifier;
    private volatile String lastError = null;
    private int ticksUntilRefresh = 0;
    /** 市場全体の判定（急落・急騰など）。recompute で更新する。 */
    private volatile Market.Result market = Market.Result.UNKNOWN;
    private volatile Market.State lastMarketState = Market.State.UNKNOWN;

    public FlipTracker(FlipConfig config) {
        this.config = config;
        this.calculator = new FlipCalculator(config.calc);
        try {
            history.load(System.currentTimeMillis());
        } catch (IOException e) {
            BazaarFlipClient.LOGGER.warn("価格の履歴を読めませんでした", e);
        }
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
                        recordHistory();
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

    /** 上位の品目・お気に入り・自分の注文の価格を履歴に記録する。 */
    private void recordHistory() {
        try {
            Map<String, Product> byId = new HashMap<>();
            for (Product p : products) byId.put(p.id(), p);
            Set<String> ids = new LinkedHashSet<>();
            for (FlipResult r : top) ids.add(r.product().id());
            ids.addAll(config.favorites);
            for (MyOrder o : config.myOrders) ids.add(o.id);
            List<Product> tracked = new ArrayList<>();
            for (String id : ids) {
                Product p = byId.get(id);
                if (p != null) tracked.add(p);
            }
            history.record(System.currentTimeMillis(), tracked);
        } catch (IOException | RuntimeException e) {
            BazaarFlipClient.LOGGER.warn("価格の履歴を保存できませんでした", e);
        }
    }

    /** 設定変更後に、取得済みデータで計算し直す。警告も計算し直す。 */
    public void recompute() {
        assessMarket();
        // 罠を外しても50件そろうように、候補は多めに取って上から選ぶ
        List<FlipResult> candidates = calculator.topFlips(products, 200);
        long now = System.currentTimeMillis();
        List<FlipResult> rows = new ArrayList<>();
        Map<String, List<Warnings.Warning>> w = new HashMap<>();
        for (FlipResult r : candidates) {
            if (rows.size() >= 50) break;
            List<Warnings.Warning> ws = warningsOf(r, now);
            if (config.hideTraps && Warnings.hasTrap(ws)) continue;
            rows.add(r);
            if (!ws.isEmpty()) w.put(r.product().id(), ws);
        }
        top = rows;
        warnings = w;
    }

    /** 上位の品目の警告（HUD・一覧用）。無ければ空。 */
    public List<Warnings.Warning> warningsFor(String id) {
        return warnings.getOrDefault(id, List.of());
    }

    /** 任意の品目の警告を今計算する（品目詳細用）。 */
    public List<Warnings.Warning> warningsOf(FlipResult r) {
        return warningsOf(r, System.currentTimeMillis());
    }

    private List<Warnings.Warning> warningsOf(FlipResult r, long now) {
        if (r == null) return List.of();
        return Warnings.evaluate(r, config.warn, history, now, config.calc.taxRate, config.calc.minMarginPercent);
    }

    /** 注文を出したときに見込む1時間あたりの約定数（補正前）。品目が無ければ 0。 */
    public double expectedRate(String id, boolean sell, long qty) {
        Product p = product(id);
        return p == null ? 0 : FlipCalculator.sideRate(p, sell, qty);
    }

    /** 約定の記録から補正係数を計算し直して、計算に反映する。 */
    public void applyFillCorrection() {
        config.calc.fillCorrection = FillModel.factor(config.fills);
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

    /** 同梱のクラフト表（Bazaar と AH の両方）。 */
    public List<Crafts.Recipe> craftRecipes() {
        return CRAFT_RECIPES;
    }

    /** クラフト（1段）の見積もり。同梱の表と、今の Bazaar の価格から作る。 */
    public List<Crafts.Result> crafts() {
        Map<String, Product> byId = new HashMap<>();
        for (Product p : products) byId.put(p.id(), p);
        return Crafts.ranked(CRAFT_RECIPES, byId, config.calc.taxRate, config.calc.minMarginPercent);
    }

    private static List<Crafts.Recipe> loadCraftRecipes() {
        try (InputStream in = FlipTracker.class.getResourceAsStream("/assets/bazaarflip/crafts.json")) {
            if (in == null) return List.of();
            return Crafts.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return List.of();
        }
    }

    /** おすすめ度（1〜5）。罠・警告・市場の急変があると減点する。 */
    public int stars(FlipResult r) {
        List<Warnings.Warning> ws = warningsFor(r.product().id());
        Market.State ms = market.state();
        double pen = Score.penalty(Warnings.hasTrap(ws), !ws.isEmpty(),
                ms == Market.State.CRASH || ms == Market.State.PUMP);
        double v = Score.value(r.profitPerHour(), r.marginPercent(), r.buyFillDays(), r.sellFillDays(),
                Score.Mode.of(config.scoreMode), pen);
        return Score.stars(v);
    }

    /** 市場全体の判定（/bzflip market で表示）。 */
    public Market.Result market() { return market; }

    /** 市場全体の動きを判定する。急落・急騰になったとき、通常に戻ったときだけ通知する。 */
    private void assessMarket() {
        Market.Result r = Market.assess(products, id -> history.normal(id, config.warn.normalMinSamples));
        market = r;
        Market.State prev = lastMarketState;
        lastMarketState = r.state();
        if (prev == r.state() || r.state() == Market.State.UNKNOWN) return;
        if (r.state() == Market.State.NORMAL) {
            if (prev == Market.State.CRASH || prev == Market.State.PUMP) {
                notices.add("市場全体の動きが落ち着きました（中央値 " + pct(r.medianPercent()) + "）");
            }
            return;
        }
        double share = r.state() == Market.State.CRASH ? r.downShare() : r.upShare();
        notices.add(Market.label(r.state()) + "しています（中央値 " + pct(r.medianPercent())
                + "、同じ向きに動いた品目 " + String.format(Locale.ROOT, "%.0f%%", share * 100)
                + "）。フリップの数字は、いつもより当てにならない可能性があります");
    }

    private static String pct(double v) {
        return String.format(Locale.ROOT, "%+.1f%%", v);
    }
    public boolean hasData() { return lastUpdateMillis > 0; }
    public boolean isFetching() { return fetching.get(); }
    public String lastError() { return lastError; }

    public long secondsSinceUpdate() {
        return lastUpdateMillis == 0 ? -1 : (System.currentTimeMillis() - lastUpdateMillis) / 1000;
    }
}
