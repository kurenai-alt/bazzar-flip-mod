package com.bazaarflip;

import com.bazaarflip.core.FillModel;
import com.bazaarflip.core.FilterSet;
import com.bazaarflip.core.FlipCalculator;
import com.bazaarflip.core.Ledger;
import com.bazaarflip.core.MyOrder;
import com.bazaarflip.core.OrderLimit;
import com.bazaarflip.core.Warnings;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** config/bazaarflip.json に保存される設定。 */
public final class FlipConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("bazaarflip.json");

    public FlipCalculator.Settings calc = new FlipCalculator.Settings();
    public boolean hudEnabled = true;
    public int hudLines = 5;
    /** 取得間隔（秒）。最短10秒。 */
    public int refreshSeconds = 20;
    /** HUDの左上位置（GUI座標）。設定画面でドラッグして変更できる。 */
    public int hudX = 4;
    public int hudY = 4;
    /** 自分の注文（1位かどうかをHUDに出す）。 */
    public List<MyOrder> myOrders = new ArrayList<>();
    /** 自分の注文が抜かれた（1位でなくなった）ときにチャットでお知らせする。 */
    public boolean notifyOutbid = true;
    /** お気に入りの品目ID。 */
    public List<String> favorites = new ArrayList<>();
    /** 警告のしきい値（設定画面または /bzflip warn で変える）。 */
    public Warnings.Thresholds warn = new Warnings.Thresholds();
    /** 1日の注文上限の推定に使う、登録した注文の記録（24時間ぶん）。 */
    public List<OrderLimit.Entry> orderLog = new ArrayList<>();
    /** 1日の注文上限（コイン）。既定は 150 億。 */
    public double orderLimit = OrderLimit.DEFAULT_LIMIT;
    /** HUD に注文上限の使用量を出すか。 */
    public boolean showOrderLimit = true;
    /** 罠（投げ売り・買い上げ・板が急に開いた品目）をフリップ一覧から外すか。 */
    public boolean hideTraps = true;
    /** 約定の記録（取り分モデルの補正係数を学習する）。 */
    public List<FillModel.Fill> fills = new ArrayList<>();
    /** 自分で保存した設定テンプレート（名前 → フィルタと並べ替え）。 */
    public Map<String, FilterSet> templates = new LinkedHashMap<>();
    /** 受け取りの記録（売り・買いの金額。30日ぶん）。/bzflip profit で集計する。 */
    public List<Ledger.Entry> ledger = new ArrayList<>();
    /** おすすめ度の考え方（balanced / profit / safe）。 */
    public String scoreMode = "balanced";
    /** 2個目の HUD（今日の収支を商品ごとに出す）を表示するか。 */
    public boolean profitHudEnabled = true;
    /** Bazaar の画面の横に、フリップ一覧（Bazaar と Craft）を出すか。 */
    public boolean bazaarPanelEnabled = true;
    /** 2個目の HUD の位置（GUI座標）。-1 のときは、主の HUD の下に置く。設定画面でドラッグできる。 */
    public int profitHudX = -1;
    public int profitHudY = -1;
    /** 2個目の HUD に出す商品の行数。 */
    public int profitHudLines = 5;

    public static FlipConfig load() {
        try {
            if (Files.exists(PATH)) {
                FlipConfig c = GSON.fromJson(Files.readString(PATH), FlipConfig.class);
                if (c != null) {
                    if (c.calc == null) c.calc = new FlipCalculator.Settings();
                    if (c.myOrders == null) c.myOrders = new ArrayList<>();
                    // 名前の読み替え（別名）を既存の注文にも反映する
                    for (MyOrder o : c.myOrders) o.id = com.bazaarflip.core.Aliases.resolve(o.id);
                    if (c.favorites == null) c.favorites = new ArrayList<>();
                    if (c.templates == null) c.templates = new LinkedHashMap<>();
                    if (c.warn == null) c.warn = new Warnings.Thresholds();
                    if (c.fills == null) c.fills = new ArrayList<>();
                    if (c.orderLog == null) c.orderLog = new ArrayList<>();
                    if (c.ledger == null) c.ledger = new ArrayList<>();
                    c.calc.fillCorrection = FillModel.factor(c.fills);
                    return c;
                }
            }
        } catch (Exception e) {
            BazaarFlipClient.LOGGER.warn("設定ファイルを読めませんでした。初期値を使います", e);
        }
        FlipConfig c = new FlipConfig();
        c.save();
        return c;
    }

    public void save() {
        try {
            Files.createDirectories(PATH.getParent());
            Files.writeString(PATH, GSON.toJson(this));
        } catch (IOException e) {
            BazaarFlipClient.LOGGER.warn("設定ファイルを保存できませんでした", e);
        }
    }
}
