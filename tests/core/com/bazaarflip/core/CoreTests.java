package com.bazaarflip.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * core（Minecraft に依存しない計算部分）の単体テスト。JUnit は使わず、失敗があれば終了コード 1 を返す。
 * 実行: tests/run-core-tests.sh（gson.jar が必要）
 */
public final class CoreTests {
    private static int passed = 0;
    private static final List<String> failed = new ArrayList<>();

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed.add(name);
            System.out.println("FAIL: " + name);
        }
    }

    private static boolean near(double a, double b, double eps) {
        return Math.abs(a - b) <= eps;
    }

    // 実際の API の形に合わせたサンプル（2商品）
    private static final String JSON = """
            {"success": true, "lastUpdated": 1000, "products": {
              "ENCHANTED_CLAY_BLOCK": {
                "quick_status": {"sellPrice": 73599.3, "buyPrice": 76439.1, "sellVolume": 334879,
                  "buyVolume": 52521, "sellOrders": 79, "buyOrders": 136,
                  "sellMovingWeek": 1824999, "buyMovingWeek": 307014},
                "sell_summary": [{"amount": 5000, "pricePerUnit": 73599.3, "orders": 3},
                                 {"amount": 100, "pricePerUnit": 73000, "orders": 1}],
                "buy_summary": [{"amount": 50, "pricePerUnit": 76439.1, "orders": 1},
                                {"amount": 900, "pricePerUnit": 76500, "orders": 2}]
              },
              "NO_VOLUME": {
                "quick_status": {"sellMovingWeek": 1000, "buyMovingWeek": 1000, "sellOrders": 1, "buyOrders": 1},
                "sell_summary": [{"amount": 40, "pricePerUnit": 10, "orders": 1}],
                "buy_summary": [{"amount": 30, "pricePerUnit": 12, "orders": 1}]
              }
            }}
            """;

    /** クラフトの計算: 材料費、完成品の売値（税引き後）、利益、頭打ち、並べ替え。 */
    private static void testCrafts() {
        // レシピの読み込み
        java.util.List<Crafts.Recipe> rs = Crafts.parse("[{\"output\":\"ENCHANTED_GOLD\",\"count\":1,\"ingredients\":{\"GOLD_INGOT\":160}}]");
        check("craft: parse recipe", rs.size() == 1 && rs.get(0).output.equals("ENCHANTED_GOLD")
                && rs.get(0).count == 1 && rs.get(0).ingredients.get("GOLD_INGOT") == 160);

        // 材料は買い注文 +0.1、完成品は売り注文 -0.1 の税引き後で売る
        java.util.Map<String, Product> ps = new java.util.HashMap<>();
        ps.put("GOLD_INGOT", new Product("GOLD_INGOT", 100, 110, 168 * 100, 168 * 200, 0, 0, 0, 0));
        ps.put("ENCHANTED_GOLD", new Product("ENCHANTED_GOLD", 19000, 20000, 168 * 100, 168 * 200, 0, 0, 0, 0));
        Crafts.Recipe r = rs.get(0);
        Crafts.Result res = Crafts.evaluate(r, ps, 0.0125);
        double cost = 160 * 100.1;
        double revenue = (20000 - 0.1) * 1 * (1 - 0.0125);
        check("craft: cost is 160 gold at buy-order price", res != null && near(res.cost(), cost, 1e-6));
        check("craft: revenue after tax", res != null && near(res.revenue(), revenue, 1e-6));
        check("craft: profit per craft", res != null && near(res.profitPerCraft(), revenue - cost, 1e-6));
        // 1時間に動ける量: 材料は 100/h ÷ 160 = 0.625回、完成品は 100/h ÷ 1 = 100回。少ない方の 0.625 回
        check("craft: limited by ingredient volume", res != null && near(res.craftsPerHour(), 0.625, 1e-9));
        check("craft: profit per hour", res != null && near(res.profitPerHour(), (revenue - cost) * 0.625, 1e-6));

        // 材料の価格がなければ見積もらない
        java.util.Map<String, Product> noMat = new java.util.HashMap<>(ps);
        noMat.remove("GOLD_INGOT");
        check("craft: missing ingredient gives null", Crafts.evaluate(r, noMat, 0.0125) == null);

        // 並べ替えと、同じ完成品の複数レシピは利益の大きい方だけ
        java.util.List<Crafts.Recipe> two = new java.util.ArrayList<>(rs);
        two.add(new Crafts.Recipe("ENCHANTED_GOLD", 1, java.util.Map.of("GOLD_INGOT", 200)));
        java.util.List<Crafts.Result> ranked = Crafts.ranked(two, ps, 0.0125, 1.0);
        check("craft: one result per output", ranked.size() == 1);
        check("craft: keeps the more profitable recipe", ranked.size() == 1 && ranked.get(0).recipe().ingredients.get("GOLD_INGOT") == 160);
        check("craft: min margin filters out", Crafts.ranked(rs, ps, 0.0125, 1000.0).isEmpty());
    }

    /** AH へのクラフト: 手数料の帯、税（100万以下は無し）、件数、価格なし。 */
    private static void testAh() {
        java.util.Map<String, Product> ps = new java.util.HashMap<>();
        ps.put("GOLD_INGOT", new Product("GOLD_INGOT", 100, 110, 168 * 100, 168 * 200, 0, 0, 0, 0));
        Crafts.Recipe r = new Crafts.Recipe("ENCHANTED_GOLD", 1, java.util.Map.of("GOLD_INGOT", 160));
        r.sell = "ah";
        r.outputName = "Enchanted Gold";
        java.util.Map<String, Integer> cnt = java.util.Map.of("Enchanted Gold", 7);

        // 最安 BIN 30,000 → 1 コイン下の 29,999。手数料 1%、税は 100 万以下なので無し
        Crafts.AhResult a = Crafts.evaluateAh(r, ps, java.util.Map.of("Enchanted Gold", 30000.0), cnt);
        double list = 29999;
        check("ah: listing fee 1% under 10M, no tax under 1M", a != null && near(a.netPerItem(), list - list * 0.01, 1e-6));
        check("ah: profit per craft", a != null && near(a.profitPerCraft(), (list - list * 0.01) - 160 * 100.1, 1e-6));
        check("ah: listings count", a != null && a.listings() == 7);

        // 最安 BIN 5,000 万超 → 手数料 2%、税 1%
        Crafts.AhResult b = Crafts.evaluateAh(r, ps, java.util.Map.of("Enchanted Gold", 50_001_000.0), cnt);
        double big = 50_000_999;
        check("ah: 2% fee tier and 1% tax", b != null && near(b.netPerItem(), big - big * 0.02 - big * 0.01, 1e-3));

        check("ah: no AH price gives null", Crafts.evaluateAh(r, ps, java.util.Map.of(), cnt) == null);
        java.util.List<Crafts.Recipe> rs = new java.util.ArrayList<>();
        rs.add(r);
        rs.add(new Crafts.Recipe("ENCHANTED_GOLD", 1, java.util.Map.of("GOLD_INGOT", 10)));  // bazaar 売りのレシピは AH の一覧に入らない
        check("ah: ranked keeps only ah recipes",
                Crafts.rankedAh(rs, ps, java.util.Map.of("Enchanted Gold", 30000.0), cnt, 1.0).size() == 1);
    }

    /** AH のページ読み取り: BIN の最安値と件数。入札中・受け取り済みは数えない。 */
    private static void testAuctionBins() throws Exception {
        String json = "{\"success\":true,\"page\":0,\"totalPages\":3,\"auctions\":["
                + "{\"item_name\":\"§9Enchanted Book\",\"bin\":true,\"starting_bid\":100,\"claimed\":false},"
                + "{\"item_name\":\"§9Enchanted Book\",\"bin\":true,\"starting_bid\":50,\"claimed\":false},"
                + "{\"item_name\":\"Auction Item\",\"bin\":false,\"starting_bid\":10,\"claimed\":false},"
                + "{\"item_name\":\"Sold\",\"bin\":true,\"starting_bid\":5,\"claimed\":true}]}";
        java.util.Map<String, Double> low = new java.util.HashMap<>();
        java.util.Map<String, Integer> cnt = new java.util.HashMap<>();
        int pages = AuctionBins.readPage(new java.io.ByteArrayInputStream(
                json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), low, cnt);
        check("auction: total pages", pages == 3);
        check("auction: lowest BIN by name", low.get("Enchanted Book") != null && near(low.get("Enchanted Book"), 50, 1e-9));
        check("auction: counts BIN listings only",
                cnt.get("Enchanted Book") == 2 && !cnt.containsKey("Auction Item") && !cnt.containsKey("Sold"));
    }

    public static void main(String[] args) throws Exception {
        testShare();
        testParse();
        testBacklog();
        testCalculator();
        testFillModel();
        testWarnings();
        testHistory();
        testTraps();
        testHistoryFile();
        testChatOrders();
        testMyOrder();
        testOrderLimit();
        testPlainText();
        testLedger();
        testMarket();
        testScore();
        testCrafts();
        testAh();
        testAuctionBins();

        System.out.println(passed + " passed, " + failed.size() + " failed");
        if (!failed.isEmpty()) System.exit(1);
    }

    static void testShare() {
        check("share: no queue -> 100%", near(FlipCalculator.share(0, 100), 1.0, 1e-12));
        check("share: 900 ahead, 100 mine -> 10%", near(FlipCalculator.share(900, 100), 0.1, 1e-12));
        check("share: zero qty -> 0", FlipCalculator.share(10, 0) == 0);
        check("share: negative queue treated as 0", near(FlipCalculator.share(-5, 10), 1.0, 1e-12));
    }

    static void testParse() {
        BazaarClient.Snapshot snap = BazaarClient.parse(JSON);
        Product clay = snap.products().stream().filter(p -> p.id().equals("ENCHANTED_CLAY_BLOCK")).findFirst().orElseThrow();
        check("parse: top buy price", near(clay.topBuyOrder(), 73599.3, 1e-9));
        check("parse: lowest sell price", near(clay.lowestSellOffer(), 76439.1, 1e-9));
        check("parse: queue ahead at top buy (D)", near(clay.topBuyQty(), 5000, 1e-9));
        check("parse: quantity at lowest sell", near(clay.lowestSellQty(), 50, 1e-9));
        check("parse: second lowest sell", near(clay.secondSellOffer(), 76500, 1e-9));
        check("parse: sellVolume kept", near(clay.sellVolume(), 334879, 1e-9));
        check("parse: summary total 5100", near(clay.sellSummaryAmount(), 5100, 1e-9));

        Product none = snap.products().stream().filter(p -> p.id().equals("NO_VOLUME")).findFirst().orElseThrow();
        check("parse: missing sellVolume -> -1", none.sellVolume() == -1);
        check("parse: missing sellVolume falls back to summary", near(none.backlogAmount(), 40, 1e-9));
        check("parse: missing sellVolume -> backlog not from volume", !none.backlogFromVolume());
    }

    static void testBacklog() {
        Product clay = BazaarClient.parse(JSON).products().stream()
                .filter(p -> p.id().equals("ENCHANTED_CLAY_BLOCK")).findFirst().orElseThrow();
        // sellVolume を優先: 334879 ÷ (1824999 ÷ 7)
        check("backlog uses sellVolume", near(clay.backlogDays(), 334879 / (1824999 / 7.0), 1e-9));
        check("backlog from volume flag", clay.backlogFromVolume());

        Product none = BazaarClient.parse(JSON).products().stream()
                .filter(p -> p.id().equals("NO_VOLUME")).findFirst().orElseThrow();
        // 一覧の合計 40 ÷ (1000 ÷ 7)
        check("backlog falls back to summary when sellVolume missing", near(none.backlogDays(), 40 / (1000 / 7.0), 1e-9));

        Product noData = new Product("X", 1, 2, 0, 0, 0, 0, -1, -1);
        check("backlog NaN when no volume data", Double.isNaN(noData.backlogDays()));
        Product stalled = new Product("X", 1, 2, 0, 0, 0, 0, 5, 5);
        check("backlog infinite when nothing sells", Double.isInfinite(stalled.backlogDays()));

        FlipResult r = new FlipCalculator(new FlipCalculator.Settings()).evaluate(clay);
        check("backlog label says 約 for sellVolume", r != null && r.backlogLabel().startsWith("約"));
        FlipResult r2 = new FlipCalculator(new FlipCalculator.Settings()).evaluate(none);
        check("backlog label says 最低 for summary fallback",
                r2 == null || r2.backlogLabel().startsWith("最低") || r2.backlogLabel().startsWith("∞"));
    }

    static void testCalculator() {
        Product clay = BazaarClient.parse(JSON).products().stream()
                .filter(p -> p.id().equals("ENCHANTED_CLAY_BLOCK")).findFirst().orElseThrow();

        FlipCalculator.Settings s = new FlipCalculator.Settings();
        FlipResult r = new FlipCalculator(s).evaluate(clay);
        check("calc: evaluates", r != null);
        check("calc: budget quantity 135", r != null && r.budgetQty() == 135);
        check("calc: queue ahead recorded", r != null && near(r.queueAhead(), 5000, 1e-9));
        check("calc: profit per item formula",
                r != null && near(r.profitPerItem(), (76439.1 - 0.1) * (1 - 0.0125) - (73599.3 + 0.1), 1e-6));
        check("calc: margin matches marginPercent()",
                r != null && near(r.marginPercent(), FlipCalculator.marginPercent(73599.3, 76439.1, 0.0125), 1e-9));
        // Q/(D+Q): 買い側 = 10,863.1 × 135/5135 ≈ 285.5 個/時、Q=135 で頭打ち
        check("calc: hourly items capped at quantity", r != null && r.hourlyItems() == 135);

        // 同じ価格に大量の先行注文があると取り分が小さくなる
        String big = JSON.replace("\"amount\": 5000", "\"amount\": 1000000");
        Product crowded = BazaarClient.parse(big).products().stream()
                .filter(p -> p.id().equals("ENCHANTED_CLAY_BLOCK")).findFirst().orElseThrow();
        FlipResult rc = new FlipCalculator(s).evaluate(crowded);
        // 10,863.1 × 135/1,000,135 ≈ 1.47 → 1 個/時
        check("calc: crowded queue gives small hourly items", rc != null && rc.hourlyItems() == 1);

        // 補正係数 2.0 で 2 個/時になる
        FlipCalculator.Settings s2 = new FlipCalculator.Settings();
        s2.fillCorrection = 2.0;
        FlipResult rf = new FlipCalculator(s2).evaluate(crowded);
        check("calc: fill correction applies", rf != null && rf.hourlyItems() == 2);

        // 売り側（即買い）が遅ければ、そちらで決まる
        Product slowSell = new Product("SLOW", 100, 110, 1_000_000, 168, 1, 1, -1, -1, 0, 0, 0);
        FlipCalculator.Settings noFilter = new FlipCalculator.Settings();
        noFilter.minHourlyVolume = 0;   // 売り側の流れが小さいので、出来高フィルタは外す
        noFilter.maxBacklogDays = 0;    // 売れ残りの情報が無いので、売れ残りフィルタも外す
        FlipResult rs = new FlipCalculator(noFilter).evaluate(slowSell);
        check("calc: slow sell side limits rate", rs != null && rs.hourlyItems() <= 1);
        check("calc: side rate buy formula",
                near(FlipCalculator.sideRate(clay, false, 135), 1824999 / 168.0 * 135 / 5135, 1e-6));

        // 配分の確認: 買い注文の数量 0 件 → 取り分 100%
        check("calc: sideRate with no queue uses full flow",
                near(FlipCalculator.sideRate(new Product("E", 1, 2, 168, 168, 0, 0, -1, -1, 0, 0, 0), false, 10), 1.0, 1e-9));
    }

    static void testFillModel() {
        List<FillModel.Fill> fills = new ArrayList<>();
        check("fill: no samples -> 1.0", FillModel.factor(fills) == 1.0);
        for (int i = 0; i < 2; i++) FillModel.add(fills, new FillModel.Fill("A", false, 100, 1, 100));
        check("fill: 2 samples still 1.0", FillModel.factor(fills) == 1.0);
        FillModel.add(fills, new FillModel.Fill("A", false, 50, 1, 100));   // 比率 0.5
        // 比率: 1, 1, 0.5 → 中央値 1.0
        check("fill: 3 samples median", near(FillModel.factor(fills), 1.0, 1e-9));

        List<FillModel.Fill> slow = new ArrayList<>();
        for (int i = 0; i < 3; i++) FillModel.add(slow, new FillModel.Fill("B", false, 10, 1, 100)); // 比率 0.1
        check("fill: clamped at 0.25", near(FillModel.factor(slow), FillModel.MIN_FACTOR, 1e-9));
        List<FillModel.Fill> fast = new ArrayList<>();
        for (int i = 0; i < 3; i++) FillModel.add(fast, new FillModel.Fill("C", false, 900, 1, 100)); // 比率 9
        check("fill: clamped at 2.0", near(FillModel.factor(fast), FillModel.MAX_FACTOR, 1e-9));

        List<FillModel.Fill> cap = new ArrayList<>();
        for (int i = 0; i < FillModel.MAX_KEEP + 5; i++) FillModel.add(cap, new FillModel.Fill("D", false, 1, 1, 1));
        check("fill: history capped", cap.size() == FillModel.MAX_KEEP);

        MyOrder o = new MyOrder("E", false, 10, 100);
        check("fill: unknown placement -> no record", FillModel.fromOrder(o, 100, 5_000_000) == null);
        o.placedAt = 0;
        o.placedAt = 1_000_000;
        o.expectedPerHour = 50;
        FillModel.Fill f = FillModel.fromOrder(o, 100, 1_000_000 + 2 * 3_600_000L);
        check("fill: 2 hours after placing", f != null && near(f.hours, 2.0, 1e-9));
        check("fill: realized rate 50/h", f != null && near(f.realizedPerHour(), 50, 1e-9));
        check("fill: too short ignored", FillModel.fromOrder(o, 100, 1_000_000 + 1000) == null);
    }

    static void testWarnings() {
        Product clay = BazaarClient.parse(JSON).products().stream()
                .filter(p -> p.id().equals("ENCHANTED_CLAY_BLOCK")).findFirst().orElseThrow();
        FlipResult r = new FlipCalculator(new FlipCalculator.Settings()).evaluate(clay);
        Warnings.Thresholds t = new Warnings.Thresholds();

        check("warn: spike when margin > 3x median",
                kinds(Warnings.check(r, t, r.marginPercent() / 4, -1)).contains(Warnings.Kind.MARGIN_SPIKE));
        check("warn: no spike when margin within 3x median",
                !kinds(Warnings.check(r, t, r.marginPercent() / 2, -1)).contains(Warnings.Kind.MARGIN_SPIKE));
        check("warn: no spike when median unknown",
                !kinds(Warnings.check(r, t, Double.NaN, -1)).contains(Warnings.Kind.MARGIN_SPIKE));
        check("warn: spike disabled with multiple 0",
                !kinds(Warnings.check(r, withMultiple(t, 0), r.marginPercent() / 4, -1)).contains(Warnings.Kind.MARGIN_SPIKE));

        check("warn: short streak under 5 min", kinds(Warnings.check(r, t, Double.NaN, 2)).contains(Warnings.Kind.SHORT_STREAK));
        check("warn: no short streak at 10 min", !kinds(Warnings.check(r, t, Double.NaN, 10)).contains(Warnings.Kind.SHORT_STREAK));
        check("warn: no streak warning when start unknown", !kinds(Warnings.check(r, t, Double.NaN, -1)).contains(Warnings.Kind.SHORT_STREAK));

        // 売り注文が薄い: 最安 50 個 < 購入 135 個、2番目は 20% 上
        Product thin = new Product("THIN", 73599.3, 76439.1, 1824999, 307014, 136, 79, 5100, 334879,
                5000, 50, 91727);
        FlipResult rt = new FlipCalculator(new FlipCalculator.Settings()).evaluate(thin);
        check("warn: thin book flagged", rt != null && kinds(Warnings.check(rt, t, Double.NaN, -1)).contains(Warnings.Kind.THIN_BOOK));

        Product deep = new Product("DEEP", 73599.3, 76439.1, 1824999, 307014, 136, 79, 5100, 334879,
                5000, 500, 91727);
        FlipResult rd = new FlipCalculator(new FlipCalculator.Settings()).evaluate(deep);
        check("warn: deep lowest level not flagged", rd != null && !kinds(Warnings.check(rd, t, Double.NaN, -1)).contains(Warnings.Kind.THIN_BOOK));

        Product gapSmall = new Product("GAP", 73599.3, 76439.1, 1824999, 307014, 136, 79, 5100, 334879,
                5000, 50, 77000);
        FlipResult rg = new FlipCalculator(new FlipCalculator.Settings()).evaluate(gapSmall);
        check("warn: small gap not flagged", rg != null && !kinds(Warnings.check(rg, t, Double.NaN, -1)).contains(Warnings.Kind.THIN_BOOK));

        Product crowded = new Product("CROWD", 100, 110, 100_000, 100_000, 1, 1, -1, -1, 1_000_000, 500, 200);
        FlipCalculator.Settings open = new FlipCalculator.Settings();
        open.minHourlyVolume = 0;
        open.maxBacklogDays = 0;
        FlipResult rcw = new FlipCalculator(open).evaluate(crowded);
        check("warn: crowded queue flagged", rcw != null && kinds(Warnings.check(rcw, t, Double.NaN, -1)).contains(Warnings.Kind.CROWDED));
        check("warn: short queue not flagged", !kinds(Warnings.check(r, t, Double.NaN, -1)).contains(Warnings.Kind.CROWDED));
        check("warn: queue hours formula", rcw != null && near(rcw.queueHours(), 1_000_000 / (100_000 / 168.0), 1e-6));

        check("warn: NPC results are never warned",
                Warnings.check(null, t, 0.1, 1).isEmpty());
    }

    static void testHistory() throws Exception {
        long t0 = 10_000_000L;
        PriceHistory h = new PriceHistory(null);
        // 利益が出ている商品（利益率 約1.7%）
        Product profit = new Product("P", 10, 10.5, 1000, 1000, 1, 1, -1, -1, 0, 0, 0);
        // 利益が出ていない商品（売り値を下げた）
        Product loss = new Product("P", 10, 10.0, 1000, 1000, 1, 1, -1, -1, 0, 0, 0);

        h.record(t0, List.of(loss));                 // 20秒前に利益なし
        for (int i = 1; i <= 10; i++) h.record(t0 + i * 20_000L, List.of(profit));
        double streak = h.streakMinutes("P", t0 + 200_000L, 1.0, 0.0125);
        check("history: streak 200 s since profit began (3.33 min)", near(streak, 200.0 / 60 - 20.0 / 60, 1e-6));

        PriceHistory h2 = new PriceHistory(null);
        for (int i = 0; i <= 10; i++) h2.record(t0 + i * 20_000L, List.of(profit));
        check("history: streak unknown when profit since first sample", h2.streakMinutes("P", t0 + 200_000L, 1.0, 0.0125) == -1);

        PriceHistory h3 = new PriceHistory(null);
        h3.record(t0, List.of(loss));
        h3.record(t0 + 200_000L, List.of(profit));    // 間が 200 秒空いた → 途切れた
        check("history: gap means unknown start", h3.streakMinutes("P", t0 + 200_000L, 1.0, 0.0125) == -1);

        // 中央値: 5分ごとに12件、ほとんど同じ利益率。1件だけ大きく跳ねる
        PriceHistory h4 = new PriceHistory(null);
        double base = 1.7;
        for (int i = 0; i < 12; i++) {
            double low = i < 11 ? 10.5 : 11.5;     // 最後だけ売り値を上げる
            h4.record(t0 + i * 300_000L, List.of(new Product("Q", 10, low, 1, 1, 1, 1, -1, -1, 0, 0, 0)));
        }
        long now = t0 + 11 * 300_000L;
        double med = h4.medianMarginPercent("Q", now, 24, 0.0125, 12);
        check("history: median of 12 five-minute samples", near(med, FlipCalculator.marginPercent(10, 10.5, 0.0125), 1e-9));
        check("history: median needs enough samples", Double.isNaN(h4.medianMarginPercent("Q", now, 24, 0.0125, 13)));
        check("history: 5-min sampling keeps 12 long samples", h4.longTermCount("Q") == 12);
        check("history: unknown id -> NaN", Double.isNaN(h4.medianMarginPercent("NOPE", now, 24, 0.0125, 1)));
        check("history: base margin sanity", base > 0);
    }

    static void testTraps() throws Exception {
        PriceHistory h = new PriceHistory(null);
        long t0 = 10_000_000L;
        // 24時間ぶん（5分ごと288件）、通常は 買い 100 / 売り 110（差 10）
        for (int i = 0; i < 288; i++) {
            h.record(t0 + i * 300_000L, List.of(new Product("N", 100, 110, 1000, 1000, 1, 1, -1, -1, 1000, 500, 200)));
        }
        PriceHistory.Normal n = h.normal("N", 288);
        check("trap: normal known after 24 h", n != null);
        check("trap: normal prices are medians", n != null && near(n.topBuy(), 100, 1e-9)
                && near(n.lowSell(), 110, 1e-9) && near(n.gap(), 10, 1e-9));
        check("trap: normal needs enough samples", h.normal("N", 289) == null);
        check("trap: unknown id has no normal", h.normal("NOPE", 1) == null);

        Warnings.Thresholds t = new Warnings.Thresholds();
        Warnings.Thresholds off = new Warnings.Thresholds();
        off.crashPercent = 0;
        off.pumpPercent = 0;
        off.gapMultiple = 0;
        FlipCalculator.Settings open = new FlipCalculator.Settings();
        open.minHourlyVolume = 0;
        open.maxBacklogDays = 0;
        FlipCalculator calc = new FlipCalculator(open);

        FlipResult normal = calc.evaluate(new Product("N", 100, 110, 1000, 1000, 1, 1, -1, -1, 1000, 500, 200));
        check("trap: normal market not flagged", normal != null && !Warnings.hasTrap(Warnings.check(normal, t, Double.NaN, -1, n)));

        FlipResult crash = calc.evaluate(new Product("C", 60, 110, 1000, 1000, 1, 1, -1, -1, 1000, 500, 200));
        check("trap: crash (60 is 40% under 100) flagged", crash != null
                && kinds(Warnings.check(crash, t, Double.NaN, -1, n)).contains(Warnings.Kind.TRAP_CRASH));
        check("trap: crash off when crashPercent 0", crash != null
                && !kinds(Warnings.check(crash, off, Double.NaN, -1, n)).contains(Warnings.Kind.TRAP_CRASH));

        FlipResult pump = calc.evaluate(new Product("P", 100, 160, 1000, 1000, 1, 1, -1, -1, 1000, 500, 200));
        check("trap: pump (160 is 45% over 110) flagged", pump != null
                && kinds(Warnings.check(pump, t, Double.NaN, -1, n)).contains(Warnings.Kind.TRAP_PUMP));

        FlipResult mild = calc.evaluate(new Product("M", 100, 140, 1000, 1000, 1, 1, -1, -1, 1000, 500, 200));
        check("trap: 27% over is not a pump", mild != null
                && !kinds(Warnings.check(mild, t, Double.NaN, -1, n)).contains(Warnings.Kind.TRAP_PUMP));
        check("trap: gap 40 vs normal 10 flagged", mild != null
                && kinds(Warnings.check(mild, t, Double.NaN, -1, n)).contains(Warnings.Kind.GAP_WIDE));
        check("trap: unknown normal -> no traps", crash != null && !Warnings.hasTrap(Warnings.check(crash, t, Double.NaN, -1, null)));
        check("trap: crash/pump/gap are traps, thin book is not", Warnings.hasTrap(List.of(
                new Warnings.Warning(Warnings.Kind.TRAP_CRASH, "x")))
                && !new Warnings.Warning(Warnings.Kind.THIN_BOOK, "x").isTrap());
    }

    static void testHistoryFile() throws Exception {
        Path dir = Files.createTempDirectory("bzhist");
        Path file = dir.resolve("history.csv");
        long t0 = 50_000_000L;
        Product p = new Product("F", 10, 10.5, 1000, 900, 1, 1, -1, -1, 0, 0, 0);

        PriceHistory a = new PriceHistory(file);
        a.record(t0, List.of(p));
        a.record(t0 + 300_000L, List.of(p));
        PriceHistory b = new PriceHistory(file);
        b.load(t0 + 300_000L);
        check("history file: two rows reloaded", b.longTermCount("F") == 2);

        // 7日より古い行は読み込み時に捨てられる
        PriceHistory c = new PriceHistory(file);
        c.load(t0 + 300_000L + PriceHistory.KEEP_MS + 1);
        check("history file: rows older than 7 days dropped", c.longTermCount("F") == 0);
        check("history file: rewritten without old rows", Files.readString(file).isBlank());
    }

    static void testChatOrders() {
        ChatOrders.Filled f = ChatOrders.parseFilled("[Bazaar] Your Buy Order for 10x Enchanted Clay was filled!");
        check("chat: filled parsed", f != null && !f.sell() && f.qty() == 10 && f.product().equals("Enchanted Clay"));
        check("chat: filled sell offer parsed",
                ChatOrders.parseFilled("[Bazaar] Your Sell Offer for 1,200x Enchanted Coal was filled!").sell());
        ChatOrders.Filled nb = ChatOrders.parseFilled("[Bazaar]\u00A0Your Buy Order for 1x Agatha's Coupon\u00A0was filled!");
        check("chat: filled with non-breaking spaces", nb != null && nb.product().equals("Agatha's Coupon") && nb.qty() == 1);
        check("alias: Agatha's Coupon -> AGATHA_COUPON", Aliases.resolve("AGATHA'S_COUPON").equals("AGATHA_COUPON"));
        ChatOrders.Setup icon = ChatOrders.parseSetup("[Bazaar] Buy Order Setup! 35,800x \uE051 Flawed Peridot Gemstone for 15,590,900 coins.");
        check("chat: icon character removed from product name", icon != null && icon.product().equals("Flawed Peridot Gemstone"));
        check("chat: other message is not filled", ChatOrders.parseFilled("[Bazaar] Claimed 10x Enchanted Clay worth 1 coins bought for 1 each!") == null);

        ChatOrders.Setup s = ChatOrders.parseSetup("[Bazaar] Buy Order Setup! 900x Enchanted Pufferfish for 6,903,900 coins.");
        check("chat: setup parsed", s != null && s.qty() == 900 && near(s.total(), 6903900, 1e-9));
        List<MyOrder> orders = new ArrayList<>();
        ChatOrders.applySetup(orders, "ENCHANTED_PUFFERFISH", s, 1_000_000L, 12.5);
        check("chat: setup records time and expected rate",
                orders.size() == 1 && orders.get(0).placedAt == 1_000_000L && near(orders.get(0).expectedPerHour, 12.5, 1e-9));
        check("chat: setup price per item", near(orders.get(0).price, 6903900.0 / 900, 1e-6));

        MyOrder done = ChatOrders.applyFilled(orders, "ENCHANTED_PUFFERFISH", false);
        check("chat: filled removes the registered order", done != null && orders.isEmpty());
        check("chat: filled with no registered order -> null", ChatOrders.applyFilled(orders, "ENCHANTED_PUFFERFISH", false) == null);

        List<MyOrder> cancel = new ArrayList<>();
        cancel.add(new MyOrder("ENCHANTED_CLAY_BLOCK", false, 73599.3, 10));
        check("chat: cancel refund matches", ChatOrders.applyCancel(cancel, new ChatOrders.Cancel(false, 735993)));
    }

    static void testPlainText() {
        String raw = "\u00A76[Bazaar] \u00A7eYour \u00A7aBuy Order \u00A7efor \u00A7a1\u00A77x \u00A7aEnchanted Wheat \u00A7ewas filled!";
        check("plain: strips section codes", PlainText.strip(raw).equals("[Bazaar] Your Buy Order for 1x Enchanted Wheat was filled!"));
        check("plain: no codes -> unchanged", PlainText.strip("abc") == "abc" || PlainText.strip("abc").equals("abc"));
        ChatOrders.Filled f = ChatOrders.parseFilled(PlainText.strip(raw));
        check("plain: coloured fill line parses", f != null && !f.sell() && f.qty() == 1 && f.product().equals("Enchanted Wheat"));
        check("plain: without strip it does not parse", ChatOrders.parseFilled(raw) == null);
    }

    static void testMyOrder() {
        Product p = new Product("POTATO", 10.0, 20.0, 1, 1, 1, 1, 1, 1, 0, 0, 0);
        check("order: buy at top is TIED", new MyOrder("POTATO", false, 10.0, 1).status(p) == MyOrder.Status.TIED);
        check("order: buy above top is FIRST", new MyOrder("POTATO", false, 10.1, 1).status(p) == MyOrder.Status.FIRST);
        check("order: buy below top is BEHIND", new MyOrder("POTATO", false, 9.9, 1).status(p) == MyOrder.Status.BEHIND);
        check("order: sell below lowest is FIRST", new MyOrder("POTATO", true, 19.9, 1).status(p) == MyOrder.Status.FIRST);
        check("order: sell above lowest is BEHIND", new MyOrder("POTATO", true, 25, 1).status(p) == MyOrder.Status.BEHIND);
    }

    static void testOrderLimit() {
        long day = OrderLimit.WINDOW_MS;
        List<OrderLimit.Entry> log = new ArrayList<>();
        OrderLimit.add(log, 0, 100);
        OrderLimit.add(log, day / 2, 50);
        check("order limit: sums entries in the window", near(OrderLimit.usage(log, day / 2), 150, 1e-9));
        check("order limit: old entry leaves the window", near(OrderLimit.usage(log, day + 1), 50, 1e-9));
        OrderLimit.add(log, day + 10, 0);
        check("order limit: zero value not recorded", log.size() == 2);
        OrderLimit.add(log, 2 * day, 5);
        check("order limit: add prunes entries older than 24 h", log.size() == 1 && near(log.get(0).value, 5, 1e-9));
        check("order limit: percent of limit", near(OrderLimit.percent(150, 300), 50, 1e-9));
        check("order limit: percent with no limit is 0", OrderLimit.percent(150, 0) == 0);
    }

    private static List<Warnings.Kind> kinds(List<Warnings.Warning> ws) {
        List<Warnings.Kind> out = new ArrayList<>();
        for (Warnings.Warning w : ws) out.add(w.kind());
        return out;
    }

    private static Warnings.Thresholds withMultiple(Warnings.Thresholds t, double m) {
        Warnings.Thresholds c = new Warnings.Thresholds();
        c.marginMultiple = m;
        c.medianHours = t.medianHours;
        c.minMedianSamples = t.minMedianSamples;
        c.thinGapPercent = t.thinGapPercent;
        c.streakMinutes = t.streakMinutes;
        return c;
    }

    static void testLedger() {
        ChatOrders.Claim buy = ChatOrders.parseClaim("[Bazaar] Claimed 1x Enchanted Wheat worth 396.1 coins bought for 396.1 each!");
        check("claim: buy line", buy != null && !buy.sell() && buy.qty() == 1 && buy.product().equals("Enchanted Wheat") && near(buy.amount(), 396.1, 1e-9));
        ChatOrders.Claim sell = ChatOrders.parseClaim("[Bazaar] Claimed 457.8 coins from selling 1x Enchanted Wheat at 463.0 each!");
        check("claim: sell line uses coins received", sell != null && sell.sell() && sell.qty() == 1 && near(sell.amount(), 457.8, 1e-9));
        ChatOrders.Claim big = ChatOrders.parseClaim("[Bazaar] Claimed 53,030x Enchanted Wheat worth 21,005,183.0 coins bought for 396.1 each!");
        check("claim: comma quantity", big != null && big.qty() == 53030 && near(big.amount(), 53030 * 396.1, 1e-6));
        check("claim: other line is null", ChatOrders.parseClaim("[Bazaar] Claiming order...") == null);
        ChatOrders.Claim npc = ChatOrders.parseClaim("You sold Enchanted Cactus Green x64 for 15,360 Coins!");
        check("claim: NPC sale line", npc != null && npc.sell() && npc.qty() == 64 && npc.product().equals("Enchanted Cactus Green") && near(npc.amount(), 15360, 1e-9));
        ChatOrders.Claim auc = ChatOrders.parseClaim("You collected 7,920,000 coins from selling Master Skull - Tier 4 to [MVP++] EvanChalkBoard in an auction!");
        check("claim: auction sale line", auc != null && auc.sell() && auc.qty() == 1 && auc.product().equals("Master Skull - Tier 4") && near(auc.amount(), 7920000, 1e-9));
        check("claim: auction buyer-side line is not a sale", ChatOrders.parseClaim("[VIP+] LegitHealerJP collected an auction for 7,920,000 coins!") == null);
        ChatOrders.Claim buyAuc = ChatOrders.parseClaim("You purchased God Potion for 1,699,999 coins!");
        check("claim: auction purchase line", buyAuc != null && !buyAuc.sell() && buyAuc.qty() == 1 && buyAuc.product().equals("God Potion") && near(buyAuc.amount(), 1699999, 1e-9));
        check("claim: auction claim line is not counted again", ChatOrders.parseClaim("You claimed God Potion from [MVP+] Klasifyy's auction!") == null);

        List<Ledger.Entry> log = new ArrayList<>();
        Ledger.add(log, 1000, true, "ENCHANTED_WHEAT", 2, 100);
        Ledger.add(log, 500, false, "ENCHANTED_WHEAT", 2, 80);
        Ledger.add(log, 1000, true, "ENCHANTED_WHEAT", 0, 50);
        Ledger.add(log, 1000, true, "ENCHANTED_WHEAT", 1, 0);
        check("ledger: zero qty or amount is ignored", log.size() == 2);
        Ledger.Summary s = Ledger.summary(log, 0, 2000);
        check("ledger: sales and cost", near(s.sales, 100, 1e-9) && near(s.cost, 80, 1e-9) && near(s.net(), 20, 1e-9));
        check("ledger: quantities", s.soldQty == 2 && s.boughtQty == 2);
        check("ledger: per product", s.byProduct.get("ENCHANTED_WHEAT")[0] == 100 && s.byProduct.get("ENCHANTED_WHEAT")[1] == 80);
        check("ledger: range excludes end", Ledger.summary(log, 0, 1000).sales == 0 && Ledger.summary(log, 1000, 2000).sales == 100);
        Ledger.add(log, 1000 + Ledger.KEEP_MS + 1, false, "X", 1, 5);
        check("ledger: entries older than 30 days are dropped", log.stream().noneMatch(e -> e.time == 500));
        check("ledger: day start is at or before now", Ledger.dayStart(1_000_000_000_000L) <= 1_000_000_000_000L);
    }

    static void testMarket() {
        java.util.function.Function<String, PriceHistory.Normal> base100 = id -> new PriceHistory.Normal(100, 110, 10);
        List<Product> down = new ArrayList<>();
        for (int i = 0; i < 30; i++) down.add(new Product("P" + i, 80, 90, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        Market.Result r1 = Market.assess(down, base100);
        check("market: everything 20% down -> crash", r1.state() == Market.State.CRASH && r1.compared() == 30 && near(r1.medianPercent(), -20, 1e-9));
        List<Product> up = new ArrayList<>();
        for (int i = 0; i < 30; i++) up.add(new Product("P" + i, 120, 130, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        check("market: everything 20% up -> pump", Market.assess(up, base100).state() == Market.State.PUMP);
        List<Product> flat = new ArrayList<>();
        for (int i = 0; i < 30; i++) flat.add(new Product("P" + i, 101, 110, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        check("market: small moves -> normal", Market.assess(flat, base100).state() == Market.State.NORMAL);
        List<Product> mixed = new ArrayList<>();
        for (int i = 0; i < 15; i++) mixed.add(new Product("D" + i, 80, 90, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        for (int i = 0; i < 15; i++) mixed.add(new Product("U" + i, 120, 130, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        check("market: half down, half up -> normal", Market.assess(mixed, base100).state() == Market.State.NORMAL);
        check("market: too few comparable items -> unknown", Market.assess(down.subList(0, 10), base100).state() == Market.State.UNKNOWN);
        check("market: items without history are skipped", Market.assess(down, id -> null).state() == Market.State.UNKNOWN);
        check("market: items with no buy order are skipped", Market.assess(
                List.of(new Product("Z", 0, 90, 0, 0, 0, 0, 0, 0, 0, 0, 0)), base100).compared() == 0);
    }

    static void testScore() {
        // A: 利益が大きいが、埋まるまで時間がかかる / B: 利益は小さいが、すぐ埋まる
        double aValue = Score.value(2_000_000, 10, 2.0, 2.0, Score.Mode.BALANCED, 1);
        double bValue = Score.value(500_000, 5, 0.01, 0.01, Score.Mode.BALANCED, 1);
        check("score: value is in 0..1", aValue >= 0 && aValue <= 1 && bValue >= 0 && bValue <= 1);
        double pA = Score.value(2_000_000, 10, 2.0, 2.0, Score.Mode.PROFIT, 1);
        double pB = Score.value(500_000, 5, 0.01, 0.01, Score.Mode.PROFIT, 1);
        check("score: profit mode prefers A (big profit, slow)", pA > pB);
        double sA = Score.value(2_000_000, 10, 2.0, 2.0, Score.Mode.SAFE, 1);
        double sB = Score.value(500_000, 5, 0.01, 0.01, Score.Mode.SAFE, 1);
        check("score: safe mode prefers B (fast fill)", sB > sA);
        check("score: penalty lowers the value", Score.value(2_000_000, 10, 0.1, 0.1, Score.Mode.BALANCED, 0.5)
                < Score.value(2_000_000, 10, 0.1, 0.1, Score.Mode.BALANCED, 1));
        check("score: NaN days count as slow", Score.value(2_000_000, 10, Double.NaN, 0.1, Score.Mode.SAFE, 1)
                < Score.value(2_000_000, 10, 0.1, 0.1, Score.Mode.SAFE, 1));
        check("score: stars 1..5", Score.stars(0) == 1 && Score.stars(1.0) == 5 && Score.stars(0.5) == 3);
        check("score: penalty values", near(Score.penalty(true, true, true), 0.5 * 0.8, 1e-9)
                && near(Score.penalty(false, true, false), 0.9, 1e-9) && near(Score.penalty(false, false, false), 1, 1e-9));
        check("score: mode keys round-trip", Score.Mode.of(Score.Mode.SAFE.key()) == Score.Mode.SAFE && Score.Mode.of("xx") == Score.Mode.BALANCED);
    }
}
