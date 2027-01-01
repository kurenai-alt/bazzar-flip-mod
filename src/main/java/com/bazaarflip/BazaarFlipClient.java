package com.bazaarflip;

import com.bazaarflip.core.PlainText;
import com.bazaarflip.core.Allocator;
import com.bazaarflip.core.ChatOrders;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import com.bazaarflip.core.FillModel;
import com.bazaarflip.core.FilterSet;
import com.bazaarflip.core.FlipCalculator;
import com.bazaarflip.core.FlipResult;
import com.bazaarflip.core.InputParse;
import com.bazaarflip.core.Ledger;
import com.bazaarflip.core.Market;
import com.bazaarflip.core.MyOrder;
import com.bazaarflip.core.OrderLimit;
import com.bazaarflip.core.Preset;
import com.bazaarflip.core.Product;
import com.bazaarflip.core.Score;
import com.bazaarflip.core.Crafts;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import com.bazaarflip.core.Warnings;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * Bazaar Flip Helper のクライアント側エントリポイント。
 * 表示のみで、Bazaar の操作（注文など）は一切自動化しない。
 */
public final class BazaarFlipClient implements ClientModInitializer {
    public static final String MOD_ID = "bazaarflip";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private FlipConfig config;
    private FlipTracker tracker;
    private FlipHud hud;
    private FlipProfitHud profitHud;
    private AhPrices ahPrices;
    private KeyMapping toggleHudKey;
    private KeyMapping openGuiKey;
    private KeyMapping openGuiShiftKey;
    /** チャットからコマンドで開くと、チャットが閉じるときに画面が上書きされるので次のtickで開く。 */
    private boolean openGuiNextTick;

    @Override
    public void onInitializeClient() {
        config = FlipConfig.load();
        tracker = new FlipTracker(config);

        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        toggleHudKey = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.bazaarflip.toggle_hud", InputConstants.KEY_J, category));
        openGuiKey = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.bazaarflip.open_gui", InputConstants.KEY_K, category));
        // 右シフトでも設定画面を開く（操作設定で変えられます）
        openGuiShiftKey = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.bazaarflip.open_gui_shift", InputConstants.KEY_RSHIFT, category));

        // [Bazaar] の注文メッセージ（登録・キャンセル）から自分の注文を自動で登録・削除する
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> onChatLine(message.getString()));
        tracker.setNotifier(BazaarFlipClient::notifyChat);
        ManageOrdersSync manageOrdersSync = new ManageOrdersSync(config, tracker);
        ClientTickEvents.END_CLIENT_TICK.register(manageOrdersSync::tick);
        OrderSlotHighlight.register(config, tracker);
        QuickInput.register(config, tracker);

        ahPrices = new AhPrices();
        ahPrices.start();
        new BazaarPanel(config, tracker).register();
        // 開いた容器の名前をログに残す（Bazaar 画面のタイトルを確かめるため）
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof AbstractContainerScreen<?> cs) {
                LOGGER.info("容器を開きました: {}", cs.getTitle().getString().replaceAll("§.", ""));
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggleHudKey.consumeClick()) {
                config.hudEnabled = !config.hudEnabled;
                config.save();
            }
            while (openGuiKey.consumeClick()) openGuiNextTick = true;
            while (openGuiShiftKey.consumeClick()) openGuiNextTick = true;
            if (openGuiNextTick) {
                openGuiNextTick = false;
                client.gui.setScreen(new ConfigScreen(config, tracker, hud, profitHud));
            }
            // ワールド（サーバー）に入っている間だけ取得する
            if (client.level != null) tracker.tick();
        });

        hud = new FlipHud(config, tracker);
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "hud"), hud);
        profitHud = new FlipProfitHud(config, tracker, hud);
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "profit_hud"), profitHud);
        registerCommands();
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
                literal("bzflip")
                        .executes(ctx -> showTop(ctx, 10))
                        .then(literal("top")
                                .then(argument("count", IntegerArgumentType.integer(1, 50))
                                        .executes(ctx -> showTop(ctx, IntegerArgumentType.getInteger(ctx, "count")))))
                        .then(literal("item")
                                .then(argument("id", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            String rem = builder.getRemaining().toUpperCase(Locale.ROOT);
                                            for (Product p : tracker.products()) {
                                                if (p.id().startsWith(rem)) builder.suggest(p.id());
                                            }
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> showItem(ctx, StringArgumentType.getString(ctx, "id")))))
                        .then(literal("refresh").executes(ctx -> {
                            boolean started = tracker.refresh();
                            info(ctx, started ? "Bazaarデータを更新しています…（数秒後に /bzflip）" : "すでに更新中です");
                            return 1;
                        }))
                        .then(literal("hud").executes(ctx -> {
                            config.hudEnabled = !config.hudEnabled;
                            config.save();
                            info(ctx, "HUD表示: " + (config.hudEnabled ? "ON" : "OFF"));
                            return 1;
                        }))
                        .then(literal("budget")
                                .then(argument("coins", DoubleArgumentType.doubleArg(1))
                                        .executes(ctx -> {
                                            config.calc.budget = DoubleArgumentType.getDouble(ctx, "coins");
                                            applySettings(ctx, "予算: " + FlipResult.coins(config.calc.budget));
                                            return 1;
                                        })))
                        .then(literal("tax")
                                .then(argument("percent", DoubleArgumentType.doubleArg(0, 10))
                                        .executes(ctx -> {
                                            config.calc.taxRate = DoubleArgumentType.getDouble(ctx, "percent") / 100.0;
                                            applySettings(ctx, String.format("税率: %.3f%%", config.calc.taxRate * 100));
                                            return 1;
                                        })))
                        .then(literal("minvolume")
                                .then(argument("perHour", DoubleArgumentType.doubleArg(0))
                                        .executes(ctx -> {
                                            config.calc.minHourlyVolume = DoubleArgumentType.getDouble(ctx, "perHour");
                                            applySettings(ctx, "最低取引量: " + FlipResult.coins(config.calc.minHourlyVolume) + "/時");
                                            return 1;
                                        })))
                        .then(literal("minmargin")
                                .then(argument("percent", DoubleArgumentType.doubleArg(0))
                                        .executes(ctx -> {
                                            config.calc.minMarginPercent = DoubleArgumentType.getDouble(ctx, "percent");
                                            applySettings(ctx, String.format("最低利益率: %.1f%%", config.calc.minMarginPercent));
                                            return 1;
                                        })))
                        // /bzflip backlog <30m | 12h | 3d | 3>  単位なしは日。0以下でフィルタなし
                        .then(literal("backlog")
                                .then(argument("value", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            for (String v : new String[]{"30m", "6h", "12h", "3d", "0"}) builder.suggest(v);
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> {
                                            Double days = parseBacklogDays(StringArgumentType.getString(ctx, "value"));
                                            if (days == null) {
                                                ctx.getSource().sendError(Component.translatable("bazaarflip.backlog.invalid"));
                                                return 0;
                                            }
                                            return setBacklog(ctx, days);
                                        })))
                        // /bzflip fill <30m | 12h | 3d | 0>  買い注文が埋まる目安の上限。0以下でフィルタなし
                        .then(literal("fill")
                                .then(argument("value", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            for (String v : new String[]{"30m", "1h", "6h", "1d", "0"}) builder.suggest(v);
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> {
                                            Double days = parseBacklogDays(StringArgumentType.getString(ctx, "value"));
                                            if (days == null) {
                                                ctx.getSource().sendError(Component.translatable("bazaarflip.backlog.invalid"));
                                                return 0;
                                            }
                                            config.calc.maxBuyFillDays = days <= 0 ? 0 : days;
                                            applySettings(ctx, Component.translatable("bazaarflip.fill.set",
                                                    days > 0 ? FlipResult.backlog(days) : Component.translatable("bazaarflip.backlog.off").getString()).getString());
                                            return 1;
                                        })))
                        // /bzflip warn  警告のしきい値。margin <倍率> / median <時間> / gap <%> / streak <分>（0以下で無効）
                        .then(literal("warn")
                                .executes(ctx -> showWarn(ctx))
                                .then(literal("margin").then(argument("value", DoubleArgumentType.doubleArg(0))
                                        .executes(ctx -> setWarn(ctx, "margin", DoubleArgumentType.getDouble(ctx, "value")))))
                                .then(literal("median").then(argument("value", DoubleArgumentType.doubleArg(0, 168))
                                        .executes(ctx -> setWarn(ctx, "median", DoubleArgumentType.getDouble(ctx, "value")))))
                                .then(literal("gap").then(argument("value", DoubleArgumentType.doubleArg(0, 100))
                                        .executes(ctx -> setWarn(ctx, "gap", DoubleArgumentType.getDouble(ctx, "value")))))
                                .then(literal("crowded").then(argument("value", DoubleArgumentType.doubleArg(0, 1000))
                                        .executes(ctx -> setWarn(ctx, "crowded", DoubleArgumentType.getDouble(ctx, "value")))))
                                .then(literal("crash").then(argument("value", DoubleArgumentType.doubleArg(0, 100))
                                        .executes(ctx -> setWarn(ctx, "crash", DoubleArgumentType.getDouble(ctx, "value")))))
                                .then(literal("pump").then(argument("value", DoubleArgumentType.doubleArg(0, 1000))
                                        .executes(ctx -> setWarn(ctx, "pump", DoubleArgumentType.getDouble(ctx, "value")))))
                                .then(literal("spread").then(argument("value", DoubleArgumentType.doubleArg(0, 1000))
                                        .executes(ctx -> setWarn(ctx, "spread", DoubleArgumentType.getDouble(ctx, "value")))))
                                .then(literal("streak").then(argument("value", DoubleArgumentType.doubleArg(0, 60))
                                        .executes(ctx -> setWarn(ctx, "streak", DoubleArgumentType.getDouble(ctx, "value"))))))
                        // /bzflip profit  今日の受け取り（売りの受け取り額 − 買いの支払い額）
                        .then(literal("profit")
                                .executes(ctx -> showProfit(ctx))
                                .then(literal("week").executes(ctx -> showProfitWeek(ctx))))
                        // /bzflip market  市場全体が急落・急騰しているかの判定
                        .then(literal("market").executes(ctx -> showMarket(ctx)))
                        // /bzflip craft  クラフト（1段）の上位を出す
                        .then(literal("craft")
                                .executes(ctx -> showCraft(ctx))
                                .then(literal("ah").executes(ctx -> showCraftAh(ctx))))
                        // /bzflip score balanced|profit|safe  おすすめ度（★）の考え方を切り替える
                        .then(literal("score")
                                .executes(ctx -> showScore(ctx))
                                .then(literal("balanced").executes(ctx -> setScore(ctx, "balanced")))
                                .then(literal("profit").executes(ctx -> setScore(ctx, "profit")))
                                .then(literal("safe").executes(ctx -> setScore(ctx, "safe"))))
                        // /bzflip traps on|off  罠の品目（投げ売り・買い上げ・板が急に開いた）をフリップ一覧から外す
                        .then(literal("traps")
                                .then(literal("on").executes(ctx -> setTraps(ctx, true)))
                                .then(literal("off").executes(ctx -> setTraps(ctx, false))))
                        // /bzflip preset short|long  テンプレートを適用（予算などは変えない）
                        .then(literal("preset")
                                .then(literal("short").executes(ctx -> applyPreset(ctx, Preset.SHORT)))
                                .then(literal("long").executes(ctx -> applyPreset(ctx, Preset.LONG))))
                        // /bzflip fav add|remove|list <ID>  お気に入り（フィルタを無視して今の価格を表示）
                        .then(literal("fav")
                                .then(literal("add").then(argument("id", StringArgumentType.word())
                                        .executes(ctx -> favAdd(ctx, StringArgumentType.getString(ctx, "id")))))
                                .then(literal("remove").then(argument("id", StringArgumentType.word())
                                        .executes(ctx -> favRemove(ctx, StringArgumentType.getString(ctx, "id")))))
                                .then(literal("list").executes(ctx -> favList(ctx))))
                        // /bzflip split [N]  予算を上位N件（既定3）に等分して何個ずつ買うか
                        .then(literal("split")
                                .executes(ctx -> split(ctx, 3))
                                .then(argument("n", IntegerArgumentType.integer(1, 20))
                                        .executes(ctx -> split(ctx, IntegerArgumentType.getInteger(ctx, "n")))))
                        // /bzflip template save|use|delete <名前> / list  自分の設定テンプレート（フィルタと並べ替え）
                        .then(literal("template")
                                .then(literal("save").then(argument("name", StringArgumentType.word())
                                        .executes(ctx -> templateSave(ctx, StringArgumentType.getString(ctx, "name")))))
                                .then(literal("use").then(argument("name", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            config.templates.keySet().forEach(builder::suggest);
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> templateUse(ctx, StringArgumentType.getString(ctx, "name")))))
                                .then(literal("delete").then(argument("name", StringArgumentType.word())
                                        .executes(ctx -> templateDelete(ctx, StringArgumentType.getString(ctx, "name")))))
                                .then(literal("list").executes(ctx -> templateList(ctx))))
                        // /bzflip myorder buy|sell <ID> <価格> [個数]  /  remove <ID>  /  list
                        .then(literal("myorder")
                                .then(literal("buy").then(myOrderArgs(false)))
                                .then(literal("sell").then(myOrderArgs(true)))
                                .then(literal("remove").then(argument("id", StringArgumentType.word())
                                        .executes(ctx -> myOrderRemove(ctx, StringArgumentType.getString(ctx, "id")))))
                                .then(literal("filled")
                                        .then(literal("buy").then(argument("id", StringArgumentType.word())
                                                .executes(ctx -> myOrderFilled(ctx, StringArgumentType.getString(ctx, "id"), false))))
                                        .then(literal("sell").then(argument("id", StringArgumentType.word())
                                                .executes(ctx -> myOrderFilled(ctx, StringArgumentType.getString(ctx, "id"), true)))))
                                .then(literal("list").executes(ctx -> myOrderList(ctx))))
                        // /bzflip find <文字>  商品IDと表示名を探す（名前がずれているときの確認用）
                        .then(literal("find").then(argument("text", StringArgumentType.word())
                                .executes(ctx -> findProducts(ctx, StringArgumentType.getString(ctx, "text")))))
                        .then(literal("gui").executes(ctx -> { openGuiNextTick = true; return 1; }))
                        .then(literal("config").executes(ctx -> { openGuiNextTick = true; return 1; }))
                        .then(literal("sort")
                                .then(literal("hour").executes(ctx -> setSort(ctx, FlipCalculator.SortMode.PROFIT_PER_HOUR)))
                                .then(literal("total").executes(ctx -> setSort(ctx, FlipCalculator.SortMode.TOTAL_PROFIT)))
                                .then(literal("item").executes(ctx -> setSort(ctx, FlipCalculator.SortMode.PROFIT_PER_ITEM)))
                                .then(literal("backlog").executes(ctx -> setSort(ctx, FlipCalculator.SortMode.BACKLOG)))
                                .then(literal("fill").executes(ctx -> setSort(ctx, FlipCalculator.SortMode.BUY_FILL)))
                                .then(literal("cycle").executes(ctx -> setSort(ctx, FlipCalculator.SortMode.CYCLE_TIME))))
                        .then(literal("enchants").executes(ctx -> {
                            config.calc.includeEnchantments = !config.calc.includeEnchantments;
                            applySettings(ctx, "エンチャント本: " + (config.calc.includeEnchantments ? "含める" : "除外"));
                            return 1;
                        }))
                        .then(literal("mode")
                                .then(literal("bazaar").executes(ctx -> setMode(ctx, FlipCalculator.FlipMode.BAZAAR)))
                                .then(literal("npc").executes(ctx -> setMode(ctx, FlipCalculator.FlipMode.NPC))))
                        .then(literal("maxoffers")
                                .then(argument("count", IntegerArgumentType.integer(0, 1000))
                                        .executes(ctx -> {
                                            config.calc.maxOffers = IntegerArgumentType.getInteger(ctx, "count");
                                            applySettings(ctx, "注文数の上限: " + (config.calc.maxOffers > 0 ? config.calc.maxOffers + "件" : "無制限"));
                                            return 1;
                                        })))
                        .then(literal("maxitems")
                                .then(argument("value", StringArgumentType.word())
                                        .executes(ctx -> {
                                            Double v = InputParse.coins(StringArgumentType.getString(ctx, "value"));
                                            if (v == null || v < 0) {
                                                ctx.getSource().sendError(Component.literal("数値が読めません（例: 20, 500k, 0=無制限）"));
                                                return 0;
                                            }
                                            config.calc.maxItems = (long) Math.floor(v);
                                            applySettings(ctx, "個数の上限: " + (config.calc.maxItems > 0 ? String.format("%,d個", config.calc.maxItems) : "無制限"));
                                            return 1;
                                        })))
                        .then(literal("limit")
                                .executes(ctx -> showLimit(ctx))
                                .then(literal("set").then(argument("value", StringArgumentType.word())
                                        .executes(ctx -> setLimit(ctx, StringArgumentType.getString(ctx, "value")))))
                                .then(literal("reset").executes(ctx -> resetLimit(ctx))))
                        .then(literal("settings").executes(this::showSettings))
                        .then(literal("help").executes(this::showHelp))
        ));
    }

    static Double parseBacklogDays(String raw) {
        return InputParse.days(raw);
    }

    private int setBacklog(CommandContext<FabricClientCommandSource> ctx, double days) {
        config.calc.maxBacklogDays = days;
        config.save();
        tracker.recompute();
        ctx.getSource().sendFeedback((days > 0
                ? Component.translatable("bazaarflip.backlog.set", FlipResult.backlog(days))
                : Component.translatable("bazaarflip.backlog.disabled"))
                .withStyle(ChatFormatting.YELLOW));
        return 1;
    }

    private com.mojang.brigadier.builder.RequiredArgumentBuilder<FabricClientCommandSource, String> myOrderArgs(boolean sell) {
        return argument("id", StringArgumentType.word())
                .then(argument("price", StringArgumentType.word())
                        .executes(ctx -> myOrderSet(ctx, sell, StringArgumentType.getString(ctx, "id"),
                                StringArgumentType.getString(ctx, "price"), "1"))
                        .then(argument("qty", StringArgumentType.word())
                                .executes(ctx -> myOrderSet(ctx, sell, StringArgumentType.getString(ctx, "id"),
                                        StringArgumentType.getString(ctx, "price"), StringArgumentType.getString(ctx, "qty")))));
    }

    private int myOrderSet(CommandContext<FabricClientCommandSource> ctx, boolean sell, String rawId, String rawPrice, String rawQty) {
        String id = com.bazaarflip.core.Aliases.resolve(rawId);
        Double price = InputParse.coins(rawPrice);
        Double qty = InputParse.coins(rawQty);
        if (price == null || price <= 0 || qty == null || qty < 1) {
            ctx.getSource().sendError(Component.literal("価格か個数が読めません（例: 12.5, 1.2m, 500k）"));
            return 0;
        }
        if (tracker.product(id) == null && tracker.hasData()) {
            ctx.getSource().sendError(Component.literal("商品IDが見つかりません: " + id));
            return 0;
        }
        config.myOrders.removeIf(o -> o.id.equals(id) && o.sell == sell);
        MyOrder mine = new MyOrder(id, sell, price, (long) Math.floor(qty));
        mine.placedAt = System.currentTimeMillis(); // 手で登録した時刻（実際に出した時刻と違うことがある）
        mine.expectedPerHour = tracker.expectedRate(id, sell, mine.qty);
        config.myOrders.add(mine);
        OrderLimit.add(config.orderLog, System.currentTimeMillis(), price * mine.qty);
        config.save();
        info(ctx, (sell ? "売り" : "買い") + "注文を登録: " + id + " @" + FlipResult.coins(price));
        return 1;
    }

    private int myOrderRemove(CommandContext<FabricClientCommandSource> ctx, String rawId) {
        String id = rawId.toUpperCase(Locale.ROOT);
        if (config.myOrders.removeIf(o -> o.id.equals(id))) {
            config.save();
            info(ctx, "注文を削除: " + id);
            return 1;
        }
        ctx.getSource().sendError(Component.literal("登録されていません: " + id));
        return 0;
    }

    /** 手で約定を記録する（チャットに出なかったとき用）。注文を一覧から外して、埋まるまでの時間を記録する。 */
    private int myOrderFilled(CommandContext<FabricClientCommandSource> ctx, String rawId, boolean sell) {
        String id = com.bazaarflip.core.Aliases.resolve(rawId);
        MyOrder o = ChatOrders.applyFilled(config.myOrders, id, sell);
        if (o == null) {
            ctx.getSource().sendError(Component.literal("その注文は登録されていません: " + id));
            return 0;
        }
        FillModel.Fill fill = FillModel.fromOrder(o, o.qty, System.currentTimeMillis());
        if (fill != null) {
            FillModel.add(config.fills, fill);
            tracker.applyFillCorrection();
        }
        config.save();
        tracker.recompute();
        info(ctx, "約定を記録: " + id + " ×" + String.format("%,d", o.qty)
                + (fill == null ? "（登録時刻が不明なので補正には使いません）" : String.format("（%.1f時間で埋まる、補正 ×%.2f）", fill.hours, config.calc.fillCorrection)));
        return 1;
    }

    private int myOrderList(CommandContext<FabricClientCommandSource> ctx) {
        if (config.myOrders.isEmpty()) {
            info(ctx, "自分の注文は未登録です。/bzflip myorder buy <ID> <価格> [個数] で登録");
            return 1;
        }
        for (MyOrder o : config.myOrders) {
            Product p = tracker.product(o.id);
            String text = (o.sell ? "売" : "買") + " " + (p == null ? o.id + "（商品が見つかりません）" : p.displayName()) + " @" + FlipResult.coins(o.price)
                    + " ×" + String.format("%,d", o.qty) + " → " + o.statusText(p);
            ctx.getSource().sendFeedback(Component.literal(text).withStyle(switch (o.status(p)) {
                case FIRST -> ChatFormatting.GREEN;
                case TIED -> ChatFormatting.YELLOW;
                case BEHIND -> ChatFormatting.RED;
                case NONE -> ChatFormatting.GRAY;
            }));
        }
        return 1;
    }

    private int favAdd(CommandContext<FabricClientCommandSource> ctx, String rawId) {
        String id = rawId.toUpperCase(Locale.ROOT);
        if (tracker.product(id) == null) {
            ctx.getSource().sendError(Component.literal("商品IDが見つかりません: " + id));
            return 0;
        }
        if (!config.favorites.contains(id)) config.favorites.add(id);
        config.save();
        info(ctx, "お気に入りに追加: " + id);
        return 1;
    }

    private int favRemove(CommandContext<FabricClientCommandSource> ctx, String rawId) {
        String id = rawId.toUpperCase(Locale.ROOT);
        if (!config.favorites.remove(id)) {
            ctx.getSource().sendError(Component.literal("お気に入りにありません: " + id));
            return 0;
        }
        config.save();
        info(ctx, "お気に入りから削除: " + id);
        return 1;
    }

    private int favList(CommandContext<FabricClientCommandSource> ctx) {
        if (config.favorites.isEmpty()) {
            info(ctx, "お気に入りは未登録です。/bzflip fav add <ID> で追加");
            return 1;
        }
        for (String id : config.favorites) {
            FlipResult r = tracker.quote(id);
            if (r == null) {
                info(ctx, id + ": データなし");
                continue;
            }
            ctx.getSource().sendFeedback(Component.literal("★ " + r.product().displayName())
                    .withStyle(ChatFormatting.WHITE)
                    .append(Component.literal("  買 " + FlipResult.coins(r.buyPrice()) + " → 売 " + r.sellLabel())
                            .withStyle(ChatFormatting.AQUA))
                    .append(Component.literal(String.format("  +%s/個 (%.1f%%)", FlipResult.coins(r.profitPerItem()), r.marginPercent()))
                            .withStyle(r.profitPerItem() > 0 ? ChatFormatting.YELLOW : ChatFormatting.RED))
                    .append(Component.literal("  売り切るまで " + FlipResult.backlog(r.cycleDays()))
                            .withStyle(ChatFormatting.GRAY)));
        }
        return 1;
    }

    private int split(CommandContext<FabricClientCommandSource> ctx, int n) {
        if (!checkData(ctx)) return 0;
        List<FlipResult> ranked = tracker.top(50);
        List<Allocator.Allocation> allocs = Allocator.split(ranked, config.calc.budget, n);
        if (allocs.isEmpty()) {
            info(ctx, "条件に合う品目がないので割り振れません");
            return 1;
        }
        double budget = config.calc.budget;
        double spent = 0, profit = 0;
        info(ctx, "── 予算 " + FlipResult.coins(budget) + " を上位" + allocs.size() + "件に等分 ──");
        int i = 1;
        for (Allocator.Allocation a : allocs) {
            spent += a.cost();
            profit += a.profit();
            ctx.getSource().sendFeedback(Component.literal(i++ + ". " + a.result().product().displayName())
                    .withStyle(ChatFormatting.WHITE)
                    .append(Component.literal("  " + String.format("%,d", a.qty()) + "個 × " + FlipResult.coins(a.result().buyPrice())
                                    + " = " + FlipResult.coins(a.cost()))
                            .withStyle(ChatFormatting.AQUA))
                    .append(Component.literal("  → 利益 +" + FlipResult.coins(a.profit()))
                            .withStyle(ChatFormatting.GOLD)));
        }
        info(ctx, "合計: 使う " + FlipResult.coins(spent) + " / 売り切ると +" + FlipResult.coins(profit)
                + "（残り " + FlipResult.coins(budget - spent) + "）");
        return 1;
    }

    private int templateSave(CommandContext<FabricClientCommandSource> ctx, String name) {
        config.templates.put(name, FilterSet.from(config.calc));
        config.save();
        info(ctx, "テンプレート「" + name + "」を保存しました（フィルタと並べ替え。予算は含みません）");
        return 1;
    }

    private int templateUse(CommandContext<FabricClientCommandSource> ctx, String name) {
        FilterSet f = config.templates.get(name);
        if (f == null) {
            ctx.getSource().sendError(Component.literal("テンプレートがありません: " + name + "（/bzflip template list）"));
            return 0;
        }
        f.applyTo(config.calc);
        applySettings(ctx, "テンプレート「" + name + "」を適用");
        return 1;
    }

    private int templateDelete(CommandContext<FabricClientCommandSource> ctx, String name) {
        if (config.templates.remove(name) == null) {
            ctx.getSource().sendError(Component.literal("テンプレートがありません: " + name));
            return 0;
        }
        config.save();
        info(ctx, "テンプレート「" + name + "」を削除しました");
        return 1;
    }

    private int templateList(CommandContext<FabricClientCommandSource> ctx) {
        info(ctx, "組み込み: short（短時間） / long（長時間） → /bzflip preset short|long");
        if (config.templates.isEmpty()) {
            info(ctx, "自分のテンプレートは未保存です。/bzflip template save <名前> で今の設定を保存");
            return 1;
        }
        info(ctx, "自分のテンプレート: " + String.join(" / ", config.templates.keySet()));
        return 1;
    }

    /** 比較用の正規化: 英字と数字だけを大文字にする（空白・_・記号の違いを無視）。 */
    static String norm(String s) {
        return s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    /** 注文が全部埋まった。登録から埋まるまでの時間を記録して、取り分の補正係数を学習し直す。 */
    private void onFilled(ChatOrders.Filled f) {
        String id = resolveId(f.product());
        String side = f.sell() ? "売り" : "買い";
        MyOrder o = ChatOrders.applyFilled(config.myOrders, id, f.sell());
        if (o == null) {
            notifyChat(side + "注文が埋まりました: " + id + " ×" + String.format("%,d", f.qty()) + "（登録されていないので記録なし）");
            return;
        }
        FillModel.Fill fill = FillModel.fromOrder(o, f.qty(), System.currentTimeMillis());
        if (fill != null) {
            FillModel.add(config.fills, fill);
            tracker.applyFillCorrection();
        }
        config.save();
        tracker.recompute();
        notifyChat(side + "注文が埋まりました: " + id + " ×" + String.format("%,d", f.qty())
                + (fill == null ? "" : String.format("（%.1f時間で埋まる。補正 ×%.2f、記録 %d件）",
                        fill.hours, config.calc.fillCorrection, config.fills.size())));
    }

    private void onChatLine(String raw) {
        String line = PlainText.strip(raw);
        if (echoing || line.startsWith("[Bazaar Flip]")) return;
        ChatOrders.Setup s = ChatOrders.parseSetup(line);
        if (s != null) {
            String id = resolveId(s.product());
            ChatOrders.applySetup(config.myOrders, id, s, System.currentTimeMillis(),
                    tracker.expectedRate(id, s.sell(), s.qty()));
            OrderLimit.add(config.orderLog, System.currentTimeMillis(), s.total());
            config.save();
            notifyChat((s.sell() ? "売り" : "買い") + "注文を自動登録: " + id + " ×" + String.format("%,d", s.qty())
                    + " @" + FlipResult.coins(s.total() / s.qty()));
            return;
        }
        ChatOrders.Filled f = ChatOrders.parseFilled(line);
        if (f != null) {
            try {
                onFilled(f);
            } catch (RuntimeException e) {
                LOGGER.warn("約定の処理に失敗しました", e);
                notifyChat("約定の処理でエラー: " + e);
            }
            return;
        }
        ChatOrders.Claim cl = ChatOrders.parseClaim(line);
        if (cl != null) {
            String id = resolveId(cl.product());
            Ledger.add(config.ledger, System.currentTimeMillis(), cl.sell(), id, cl.qty(), cl.amount());
            config.save();
            notifyChat("受け取りを記録: " + (cl.sell() ? "売り " : "買い ") + id + " ×" + String.format("%,d", cl.qty())
                    + " " + FlipResult.coins(cl.amount()));
            return;
        }
        if (line.contains("was filled")) {
            LOGGER.warn("約定の文を読めませんでした: {}", line);
            notifyChat("約定の文を読めませんでした（ログに記録）: " + shorten(escapeNonAscii(line), 120));
            return;
        }
        ChatOrders.Cancel c = ChatOrders.parseCancel(line);
        if (c != null && ChatOrders.applyCancel(config.myOrders, c)) {
            config.save();
            notifyChat((c.sell() ? "売り" : "買い") + "注文のキャンセルを反映しました（残り " + config.myOrders.size() + "件）");
        }
    }

    /** 表示用に、ASCII以外の文字を 16進の表記にする（原因の確認用）。 */
    static String escapeNonAscii(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c >= 0x20 && c < 0x7f) sb.append(c);
            else sb.append(String.format("\\u%04X", (int) c));
        }
        return sb.toString();
    }

    /** チャットの商品名（例: Enchanted Pufferfish）を商品IDに変換する。見つからなければ名前から作る。 */
    private String resolveId(String product) {
        String want = norm(product);
        for (Product p : tracker.products()) {
            if (p.displayName().equalsIgnoreCase(product)) return p.id();
        }
        // 名前が「…Gemstone」でも、ID が「…_GEM」のものがある（例: FLAWED_PERIDOT_GEM）
        String gemForm = want.endsWith("GEMSTONE") ? want.substring(0, want.length() - "STONE".length()) : null;
        for (Product p : tracker.products()) {
            if (norm(p.displayName()).equals(want) || norm(p.id()).equals(want)
                    || (gemForm != null && norm(p.id()).equals(gemForm))) return p.id();
        }
        // 所有格の 's や記号は API の ID に入らないことが多いので取り除く（例: Agatha's → AGATHAS）
        return com.bazaarflip.core.Aliases.resolve(product.replace("'", "").replace("\u2019", "").replace(' ', '_'));
    }

    /** 商品IDと表示名を部分一致で探す（/bzflip find）。 */
    private int findProducts(CommandContext<FabricClientCommandSource> ctx, String text) {
        if (!checkData(ctx)) return 0;
        String want = norm(text);
        int shown = 0;
        for (Product p : tracker.products()) {
            if (!norm(p.id()).contains(want) && !norm(p.displayName()).contains(want)) continue;
            info(ctx, p.id() + "  （表示名: " + p.displayName() + "）");
            if (++shown >= 15) break;
        }
        if (shown == 0) info(ctx, "一致する商品がありません: " + text);
        return 1;
    }

    /**
     * 画面のチャットに通知を出す。出した通知はチャットの受信イベントにも届くので、
     * 送信中の再入（echoing）と、自分の通知の行（[Bazaar Flip] で始まる）は読み直さない。
     * 読み直すと、通知が通知を呼んで無限に続き、StackOverflowError でゲームが落ちる。
     */
    private static boolean echoing;

    private static void notifyChat(String msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || echoing) return;
        echoing = true;
        try {
            mc.player.sendSystemMessage(Component.literal("[Bazaar Flip] " + msg));
        } finally {
            echoing = false;
        }
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    private int applyPreset(CommandContext<FabricClientCommandSource> ctx, Preset preset) {
        preset.applyTo(config.calc);
        applySettings(ctx, "テンプレート「" + preset.label() + "」: " + preset.description());
        return 1;
    }

    private int setMode(CommandContext<FabricClientCommandSource> ctx, FlipCalculator.FlipMode mode) {
        config.calc.mode = mode;
        applySettings(ctx, "モード: " + Component.translatable(modeKey(mode)).getString());
        return 1;
    }

    static String modeKey(FlipCalculator.FlipMode mode) {
        return "bazaarflip.mode." + (mode == null ? FlipCalculator.FlipMode.BAZAAR : mode).name().toLowerCase(Locale.ROOT);
    }

    private int setSort(CommandContext<FabricClientCommandSource> ctx, FlipCalculator.SortMode mode) {
        config.calc.sortMode = mode;
        applySettings(ctx, "並べ替え: " + Component.translatable(sortKey(mode)).getString());
        return 1;
    }

    /** 埋まる目安の色: 1時間以内=緑、12時間以内=黄、1日以内=金、それ以上=赤。 */
    static ChatFormatting fillColor(double days) {
        double h = days * 24;
        if (h <= 1) return ChatFormatting.GREEN;
        if (h <= 12) return ChatFormatting.YELLOW;
        if (h <= 24) return ChatFormatting.GOLD;
        return ChatFormatting.RED;
    }

    static String sortKey(FlipCalculator.SortMode mode) {
        return "bazaarflip.sort." + mode.name().toLowerCase(Locale.ROOT);
    }

    private int showTop(CommandContext<FabricClientCommandSource> ctx, int count) {
        if (!checkData(ctx)) return 0;
        List<FlipResult> rows = tracker.top(count);
        ctx.getSource().sendFeedback(Component.literal("── " + Component.translatable(modeKey(config.calc.mode)).getString() + " 候補 上位" + rows.size() + "件（"
                + Component.translatable(sortKey(config.calc.sortMode)).getString() + "順・"
                + tracker.secondsSinceUpdate() + "秒前のデータ）──").withStyle(ChatFormatting.GOLD));
        if (rows.isEmpty()) {
            info(ctx, "条件に合う品目がありません。/bzflip settings で条件を確認してください");
            return 1;
        }
        int rank = 1;
        for (FlipResult r : rows) {
            ctx.getSource().sendFeedback(Component.literal(rank++ + ". ").withStyle(ChatFormatting.GRAY)
                    .append(Component.literal("[" + starsOf(r) + "/5] ").withStyle(ChatFormatting.GOLD))
                    .append(Component.literal(r.product().displayName()).withStyle(ChatFormatting.WHITE))
                    .append(Component.literal("  買 " + FlipResult.coins(r.buyPrice()) + " → 売 " + r.sellLabel())
                            .withStyle(ChatFormatting.AQUA))
                    .append(Component.literal(String.format("  +%s/個 (%.1f%%)", FlipResult.coins(r.profitPerItem()), r.marginPercent()))
                            .withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal("  ≈+" + FlipResult.coins(r.profitPerHour()) + "/時")
                            .withStyle(ChatFormatting.GREEN))
                    .append(Component.translatable("bazaarflip.backlog.list", r.backlogLabel())
                            .withStyle(ChatFormatting.LIGHT_PURPLE))
                    .append(Component.translatable("bazaarflip.budget.list", String.format("%,d", r.budgetQty()),
                                    FlipResult.coins(r.budgetProfit()))
                            .withStyle(ChatFormatting.GOLD))
                    .append(Component.translatable("bazaarflip.fill.list", FlipResult.backlog(r.buyFillDays()))
                            .withStyle(fillColor(r.buyFillDays()))));
            for (Warnings.Warning w : tracker.warningsFor(r.product().id())) {
                ctx.getSource().sendFeedback(Component.literal("    ⚠ " + w.text()).withStyle(ChatFormatting.YELLOW));
            }
        }
        return 1;
    }

    private int showItem(CommandContext<FabricClientCommandSource> ctx, String id) {
        if (!checkData(ctx)) return 0;
        Product p = tracker.product(id);
        if (p == null) {
            ctx.getSource().sendError(Component.literal("商品IDが見つかりません: " + id + "（Tabキーで候補が出ます）"));
            return 0;
        }
        var src = ctx.getSource();
        src.sendFeedback(Component.literal("── " + p.displayName() + " ──").withStyle(ChatFormatting.GOLD));
        src.sendFeedback(Component.literal("一番高い買い注文: " + FlipResult.coins(p.topBuyOrder()) + "（" + p.buyOrderCount() + "件）"));
        src.sendFeedback(Component.literal("一番安い売り注文: " + FlipResult.coins(p.lowestSellOffer()) + "（" + p.sellOfferCount() + "件）"));
        src.sendFeedback(Component.literal("週間の約定量: 即売り " + FlipResult.coins(p.instaSellWeek())
                + " / 即買い " + FlipResult.coins(p.instaBuyWeek())));
        Double npc = tracker.npcPrice(p.id());
        src.sendFeedback(Component.translatable("bazaarflip.npc.item",
                npc == null ? Component.translatable("bazaarflip.npc.none") : Component.literal(FlipResult.coins(npc))));
        double limit = config.calc.maxBacklogDays;
        src.sendFeedback(Component.translatable("bazaarflip.backlog.item", FlipResult.backlog(p.backlogDays()),
                limit > 0 ? Component.literal(FlipResult.backlog(limit)) : Component.translatable("bazaarflip.backlog.off"))
                .withStyle(ChatFormatting.LIGHT_PURPLE));
        FlipResult r = tracker.find(id);
        if (r == null && !config.calc.includeEnchantments && p.id().startsWith("ENCHANTMENT_")) {
            src.sendFeedback(Component.translatable("bazaarflip.enchant.excluded").withStyle(ChatFormatting.RED));
        } else if (r == null && limit > 0 && !(p.backlogDays() <= limit)) {
            src.sendFeedback(Component.translatable("bazaarflip.backlog.excluded").withStyle(ChatFormatting.RED));
        } else if (r == null) {
            src.sendFeedback(Component.literal("今の設定ではフリップ対象外です（利益なし・取引量不足など）").withStyle(ChatFormatting.RED));
        } else {
            src.sendFeedback(Component.literal(String.format("おすすめ: %s で買い注文 → %s、+%s/個 (%.1f%%)、≈+%s/時",
                    FlipResult.coins(r.buyPrice()),
                    r.npcSell() ? "NPCに " + FlipResult.coins(r.sellPrice()) + " で売る" : FlipResult.coins(r.sellPrice()) + " で売り注文",
                    FlipResult.coins(r.profitPerItem()), r.marginPercent(), FlipResult.coins(r.profitPerHour())))
                    .withStyle(ChatFormatting.GREEN));
            src.sendFeedback(Component.translatable("bazaarflip.budget.item", FlipResult.coins(config.calc.budget),
                            String.format("%,d", r.budgetQty()), FlipResult.coins(r.budgetCost()), FlipResult.coins(r.budgetProfit()))
                    .withStyle(ChatFormatting.GOLD));
            src.sendFeedback(Component.translatable("bazaarflip.fill.item",
                            String.format("%,d", r.budgetQty()),
                            FlipResult.backlog(r.buyFillDays()),
                            r.npcSell() ? Component.translatable("bazaarflip.fill.npc").getString() : FlipResult.backlog(r.sellFillDays()),
                            FlipResult.backlog(r.cycleDays()))
                    .withStyle(fillColor(r.buyFillDays())));
            src.sendFeedback(Component.literal(String.format("同値の先行 %s 個 → 自分の取り分 %.1f%%（補正 ×%.2f）",
                            FlipResult.coins(r.queueAhead()), r.buyShare() * 100, config.calc.fillCorrection))
                    .withStyle(ChatFormatting.GRAY));
            src.sendFeedback(Component.translatable("bazaarflip.fill.rate",
                            FlipResult.coins(p.instaSellWeek() / 168.0), FlipResult.coins(p.instaBuyWeek() / 168.0))
                    .withStyle(ChatFormatting.GRAY));
            src.sendFeedback(Component.translatable("bazaarflip.orders.item", r.orderCount(),
                            String.format("%,d", FlipCalculator.MAX_ORDER_SIZE), String.format("%,d", r.lastOrderSize()))
                    .withStyle(ChatFormatting.GOLD));
            for (Warnings.Warning w : tracker.warningsOf(r)) {
                src.sendFeedback(Component.literal("⚠ " + w.text()).withStyle(ChatFormatting.YELLOW));
            }
        }
        return 1;
    }

    private int showLimit(CommandContext<FabricClientCommandSource> ctx) {
        double used = OrderLimit.usage(config.orderLog, System.currentTimeMillis());
        info(ctx, String.format("注文上限（推定・24時間）: %s / %s（%.0f%%）。登録した注文の金額の合計で、キャンセルでは減らしません",
                FlipResult.coins(used), FlipResult.coins(config.orderLimit), OrderLimit.percent(used, config.orderLimit)));
        return 1;
    }

    private int setLimit(CommandContext<FabricClientCommandSource> ctx, String raw) {
        Double v = InputParse.coins(raw);
        if (v == null || v <= 0) {
            ctx.getSource().sendError(Component.literal("金額が読めません（例: 15b, 500m）"));
            return 0;
        }
        config.orderLimit = v;
        config.save();
        info(ctx, "注文上限を " + FlipResult.coins(v) + " に設定しました");
        return 1;
    }

    private int resetLimit(CommandContext<FabricClientCommandSource> ctx) {
        config.orderLog.clear();
        config.save();
        info(ctx, "注文上限の記録を消しました");
        return 1;
    }

    private int showWarn(CommandContext<FabricClientCommandSource> ctx) {
        info(ctx, "警告のしきい値: " + warnSummary());
        return 1;
    }

    private int setWarn(CommandContext<FabricClientCommandSource> ctx, String key, double value) {
        Warnings.Thresholds w = config.warn;
        switch (key) {
            case "margin" -> w.marginMultiple = value;
            case "median" -> w.medianHours = value;
            case "gap" -> w.thinGapPercent = value;
            case "streak" -> w.streakMinutes = value;
            case "crowded" -> w.crowdedHours = value;
            case "crash" -> w.crashPercent = value;
            case "pump" -> w.pumpPercent = value;
            case "spread" -> w.gapMultiple = value;
            default -> {
                return 0;
            }
        }
        applySettings(ctx, "警告のしきい値: " + warnSummary());
        return 1;
    }

    /** 今日の受け取りから、売上・仕入れ・差引を出す。商品ごとも出す。 */
    private int showProfit(CommandContext<FabricClientCommandSource> ctx) {
        long now = System.currentTimeMillis();
        Ledger.Summary s = Ledger.summary(config.ledger, Ledger.dayStart(now), now + 1);
        if (s.byProduct.isEmpty()) {
            info(ctx, "今日の受け取りの記録はありません（受け取りのチャットが出ると記録します）");
            return 1;
        }
        info(ctx, "今日の収支 " + signedCoins(s.net())
                + "（売 " + FlipResult.coins(s.sales) + " / 買 " + FlipResult.coins(s.cost) + "）");
        info(ctx, "売 " + String.format("%,d", s.soldQty) + "個 / 買 " + String.format("%,d", s.boughtQty) + "個");
        int shown = 0;
        for (Map.Entry<String, double[]> e : s.byProduct.entrySet()) {
            if (shown++ >= 10) break;
            double[] p = e.getValue();
            String name = e.getKey();
            for (Product pr : tracker.products()) {
                if (pr.id().equals(name)) {
                    name = pr.displayName();
                    break;
                }
            }
            info(ctx, "  " + shortName(name) + " 売" + (long) p[2] + " " + FlipResult.coins(p[0])
                    + " / 買" + (long) p[3] + " " + FlipResult.coins(p[1])
                    + " / " + signedCoins(p[0] - p[1]));
        }
        info(ctx, "※ 利益ではなく、今日の現金の増減の目安です");
        return 1;
    }

    /** 直近7日の収支を日ごとに出す（今日から過去へ）。 */
    private int showProfitWeek(CommandContext<FabricClientCommandSource> ctx) {
        long now = System.currentTimeMillis();
        info(ctx, "直近7日の収支（今日から過去へ）");
        double total = 0;
        for (int i = 0; i < 7; i++) {
            long from = Ledger.dayStart(now - i * Ledger.DAY_MS);
            long to = i == 0 ? now + 1 : Ledger.dayStart(now - (i - 1) * Ledger.DAY_MS);
            Ledger.Summary s = Ledger.summary(config.ledger, from, to);
            total += s.net();
            String label = i == 0 ? "今日" : Ledger.dayLabel(from);
            info(ctx, label + " " + signedCoins(s.net()) + "（売 " + FlipResult.coins(s.sales)
                    + " / 買 " + FlipResult.coins(s.cost) + "）");
        }
        info(ctx, "7日の合計 " + signedCoins(total));
        info(ctx, "※ 利益ではなく、現金の増減の目安です");
        return 1;
    }

    /** クラフト（1段）の上位を出す。材料は買い注文、完成品は売り注文の値段で見積もる。 */
    private int showCraft(CommandContext<FabricClientCommandSource> ctx) {
        List<Crafts.Result> list = tracker.crafts();
        if (list.isEmpty()) {
            info(ctx, tracker.hasData() ? "条件に合うクラフトはありません" : "価格を取得中です");
            return 1;
        }
        int shown = Math.min(10, list.size());
        info(ctx, "クラフト（1段）の上位 " + shown + " 件");
        for (int i = 0; i < shown; i++) {
            Crafts.Result r = list.get(i);
            Crafts.Recipe rc = r.recipe();
            info(ctx, (i + 1) + ". " + displayName(rc.output) + " ×" + rc.count
                    + "  +" + FlipResult.coins(r.profitPerCraft()) + " (" + String.format(Locale.ROOT, "%.1f", r.marginPercent())
                    + "%)  ≈+" + FlipResult.coins(r.profitPerHour()) + "/時");
            // チャットで折り返さないよう、材料は 4 種類までにする
            StringBuilder mats = new StringBuilder("   材料: ");
            int n = 0;
            for (Map.Entry<String, Integer> e : rc.ingredients.entrySet()) {
                if (n++ >= 4) break;
                if (n > 1) mats.append(", ");
                mats.append(displayName(e.getKey())).append("×").append(e.getValue());
            }
            if (rc.ingredients.size() > 4) mats.append(" 他").append(rc.ingredients.size() - 4).append("種");
            info(ctx, mats.toString());
        }
        info(ctx, "※ 材料は買い注文、完成品は売り注文の値段で見積もっています");
        return 1;
    }

    /** 品目IDを表示名にする（Enchanted は E X）。見つからなければ IDのまま。 */
    private String displayName(String id) {
        Product p = tracker.product(id);
        return shortName(p == null ? id : p.displayName());
    }

    /** AH へのクラフト（1段）の上位。完成品は AH の最安 BIN の 1 コイン下で、1個ずつ出す想定。 */
    private int showCraftAh(CommandContext<FabricClientCommandSource> ctx) {
        Map<String, Double> low = ahPrices.lowest();
        if (low.isEmpty()) {
            info(ctx, "AH の価格を取得中です（数分かかります）");
            return 1;
        }
        Map<String, Product> byId = new HashMap<>();
        for (Product p : tracker.products()) byId.put(p.id(), p);
        List<Crafts.AhResult> list = Crafts.rankedAh(tracker.craftRecipes(), byId, low, ahPrices.counts(),
                config.calc.minMarginPercent);
        if (list.isEmpty()) {
            info(ctx, "条件に合う AH へのクラフトはありません");
            return 1;
        }
        int shown = Math.min(10, list.size());
        long minutes = (System.currentTimeMillis() - ahPrices.updatedAt()) / 60_000;
        info(ctx, "Bazaar → AH のクラフト（1段）上位 " + shown + " 件（約 " + minutes + " 分前の価格）");
        for (int i = 0; i < shown; i++) {
            Crafts.AhResult r = list.get(i);
            Crafts.Recipe rc = r.recipe();
            info(ctx, (i + 1) + ". " + shortName(rc.outputName) + " ×" + rc.count
                    + "  +" + FlipResult.coins(r.profitPerCraft()) + " (" + String.format(Locale.ROOT, "%.1f", r.marginPercent())
                    + "%)  AH " + FlipResult.coins(r.lowestBin()) + "  出品 " + r.listings());
            StringBuilder mats = new StringBuilder("   材料: ");
            int n = 0;
            for (Map.Entry<String, Integer> e : rc.ingredients.entrySet()) {
                if (n++ >= 4) break;
                if (n > 1) mats.append(", ");
                mats.append(displayName(e.getKey())).append("×").append(e.getValue());
            }
            if (rc.ingredients.size() > 4) mats.append(" 他").append(rc.ingredients.size() - 4).append("種");
            info(ctx, mats.toString());
        }
        info(ctx, "※ AH の手数料と税を引いた額です。AH の売れる量は測っていないので、1時間の数字は出しません");
        return 1;
    }

    private int showScore(CommandContext<FabricClientCommandSource> ctx) {
        info(ctx, "おすすめ度の考え方: " + Score.Mode.of(config.scoreMode).label
                + "（/bzflip score balanced・profit・safe で変えられます）");
        return 1;
    }

    private int setScore(CommandContext<FabricClientCommandSource> ctx, String key) {
        config.scoreMode = key;
        config.save();
        info(ctx, "おすすめ度の考え方を「" + Score.Mode.of(key).label + "」にしました");
        return 1;
    }

    /** おすすめ度（1〜5）。罠・警告・市場の急変があると減点する。 */
    private int starsOf(FlipResult r) {
        return tracker.stars(r);
    }

    /** 市場全体の判定（急落・急騰など）を出す。 */
    private int showMarket(CommandContext<FabricClientCommandSource> ctx) {
        Market.Result r = tracker.market();
        info(ctx, "市場全体: " + Market.label(r.state()));
        if (r.state() == Market.State.UNKNOWN) {
            info(ctx, "比べられた品目は " + r.compared() + " 件です。" + Market.MIN_COMPARED
                    + " 件そろうと判定します（7日分の価格の記録が要ります）");
            return 1;
        }
        info(ctx, "比べた品目 " + r.compared() + " 件、通常の価格からの中央値 " + String.format(Locale.ROOT, "%+.1f%%", r.medianPercent())
                + "、下がった品目 " + String.format(Locale.ROOT, "%.0f%%", r.downShare() * 100)
                + "、上がった品目 " + String.format(Locale.ROOT, "%.0f%%", r.upShare() * 100));
        info(ctx, "判定の基準: 中央値が ±" + (int) Market.MOVE_PERCENT + "% 以上で、同じ向きに動いた品目が半分以上");
        return 1;
    }

    /** チャットの一行を短くするため、「Enchanted 」は「E 」にする。 */
    static String shortName(String name) {
        return name.startsWith("Enchanted ") ? "E " + name.substring("Enchanted ".length()) : name;
    }

    static String signedCoins(double v) {
        return (v >= 0 ? "+" : "-") + FlipResult.coins(Math.abs(v));
    }

    private int setTraps(CommandContext<FabricClientCommandSource> ctx, boolean on) {
        config.hideTraps = on;
        applySettings(ctx, "罠の品目を" + (on ? "一覧から外す" : "表示する"));
        return 1;
    }

    private String warnSummary() {
        Warnings.Thresholds w = config.warn;
        return String.format("利益率 ×%s / 中央値 %s / 売り薄さ %s / 継続 %s / 同値先行 %s / 投げ売り %s / 買い上げ %s / 板の開き ×%s / 罠を%s",
                w.marginMultiple > 0 ? String.format("%.1f", w.marginMultiple) : "off",
                w.medianHours > 0 ? String.format("%.0f時間", w.medianHours) : "off",
                w.thinGapPercent > 0 ? String.format("%.0f%%", w.thinGapPercent) : "off",
                w.streakMinutes > 0 ? String.format("%.0f分未満", w.streakMinutes) : "off",
                w.crowdedHours > 0 ? String.format("%.0f時間以上", w.crowdedHours) : "off",
                w.crashPercent > 0 ? String.format("%.0f%%安い", w.crashPercent) : "off",
                w.pumpPercent > 0 ? String.format("%.0f%%高い", w.pumpPercent) : "off",
                w.gapMultiple > 0 ? String.format("%.1f", w.gapMultiple) : "off",
                config.hideTraps ? "外す" : "表示のみ");
    }

    private int showSettings(CommandContext<FabricClientCommandSource> ctx) {
        var s = config.calc;
        info(ctx, String.format("予算 %s / 税率 %.3f%% / 最低取引量 %s/時 / 最低利益率 %.1f%% / 補正 ×%.2f / 更新間隔 %d秒 / 売れ残り上限 %s",
                FlipResult.coins(s.budget), s.taxRate * 100, FlipResult.coins(s.minHourlyVolume),
                s.minMarginPercent, s.fillCorrection, config.refreshSeconds,
                s.maxBacklogDays > 0 ? FlipResult.backlog(s.maxBacklogDays) : "なし"));
        info(ctx, String.format("モード %s / 並べ替え %s / エンチャント本 %s / 注文数上限 %s / 個数上限 %s / 買い埋まり上限 %s",
                Component.translatable(modeKey(s.mode)).getString(),
                Component.translatable(sortKey(s.sortMode)).getString(),
                s.includeEnchantments ? "含める" : "除外",
                s.maxOffers > 0 ? s.maxOffers + "件" : "無制限", s.maxItems > 0 ? String.format("%,d", s.maxItems) : "無制限",
                s.maxBuyFillDays > 0 ? FlipResult.backlog(s.maxBuyFillDays) : "なし"));
        return 1;
    }

    private int showHelp(CommandContext<FabricClientCommandSource> ctx) {
        info(ctx, "/bzflip gui または Kキー: 設定画面を開く");
        info(ctx, "/bzflip [top N] 上位表示 / item <ID> 品目詳細 / refresh 更新 / hud 表示切替(Jキー)");
        info(ctx, "/bzflip mode <bazaar|npc> / preset <short|long> / template <save|use|delete|list> <名前> / fav <add|remove|list> / split [件数] / myorder <buy|sell|filled buy|sell|remove|list> / sort <hour|total|item|backlog|fill|cycle> / enchants / maxoffers <件> / maxitems <個>");
        info(ctx, "/bzflip warn [margin <倍率>|median <時間>|gap <%>|streak <分>|crowded <時間>] 警告のしきい値（0で無効）。約定の補正は自動で学習");
        info(ctx, "/bzflip limit [set <金額>|reset] 1日の注文上限の推定（既定15b）");
        info(ctx, "/bzflip budget <コイン> / tax <%> / minvolume <個/時> / minmargin <%> / backlog <30m|12h|3d> (単位なしは日, 0以下で無効) / fill <30m|6h|1d> (買い注文が埋まる目安の上限) / settings");
        return 1;
    }

    private boolean checkData(CommandContext<FabricClientCommandSource> ctx) {
        if (tracker.hasData()) return true;
        if (tracker.lastError() != null) {
            ctx.getSource().sendError(Component.literal("Bazaarデータの取得に失敗しました: " + tracker.lastError()));
        } else {
            info(ctx, "Bazaarデータを取得中です。数秒後にもう一度試してください");
        }
        tracker.refresh();
        return false;
    }

    private void applySettings(CommandContext<FabricClientCommandSource> ctx, String msg) {
        config.save();
        tracker.recompute();
        info(ctx, msg + " に設定しました");
    }

    private static void info(CommandContext<FabricClientCommandSource> ctx, String msg) {
        ctx.getSource().sendFeedback(Component.literal(msg).withStyle(ChatFormatting.YELLOW));
    }
}
