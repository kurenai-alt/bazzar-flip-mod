package com.bazaarflip;

import com.bazaarflip.core.FilterSet;
import com.bazaarflip.core.FlipCalculator;
import com.bazaarflip.core.FlipResult;
import com.bazaarflip.core.InputParse;
import com.bazaarflip.core.Preset;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Function;

/**
 * Odin風の設定画面。
 * - 上の段は3つの列（基本・表示・テンプレート）。列の中の項目（モジュール）をクリックか右クリックすると、
 *   右側に詳細設定のパネルが開く。もう一度右クリックか「×」で閉じる。
 * - タイトル部分をドラッグで画面全体を移動、HUDもドラッグで移動できる
 * - スライダーはクリックしたまま左右にドラッグ、またはホイールで調整
 * - 右側の数値をクリックするとキーボードで直接入力（Enterで確定、Escで取り消し）
 */
public final class ConfigScreen extends Screen {
    private static final int PANEL_BG = 0xE6121216;
    private static final int HEADER_BG = 0xFF1B1B22;
    private static final int SECTION_BG = 0xFF17171D;
    private static final int ROW_HOVER = 0x18FFFFFF;
    private static final int ACCENT = 0xFF3DDC84;
    private static final int ACCENT_DIM = 0xFF1F6E44;
    private static final int TRACK = 0xFF2A2A33;
    private static final int TEXT = 0xFFE8E8EE;
    private static final int TEXT_DIM = 0xFF9A9AA8;
    private static final int OFF = 0xFF4A4A55;
    private static final int INPUT_BG = 0xFF0B0B0E;
    private static final int ERROR = 0xFFFF5555;

    /** 詳細パネルの幅。 */
    private static final int WIDTH = 230;
    private static final int HEADER_H = 20;
    private static final int DETAIL_HDR_H = 18;
    private static final int COL_W = 170;
    private static final int COL_GAP = 8;
    private static final int COLS = 3;
    private static final int MOD_H = 18;
    private static final int PAD = 6;

    private static int panelX = -1, panelY = 20;
    private static volatile boolean open;

    /** HUD 側が「設定画面が描くので自分は描かない」を判断するのに使う。 */
    public static boolean isOpen() {
        return open;
    }

    private enum Drag { NONE, PANEL, HUD, SLIDER }

    private final FlipConfig config;
    private final FlipTracker tracker;
    private final FlipHud hud;
    private final List<Section> sections = new ArrayList<>();

    /** いま詳細を開いている項目。 */
    private Section openSec;
    /** 詳細パネルの位置と高さ（描画のたびに更新。当たり判定に使う）。 */
    private int detailX, detailY, detailH;

    private Drag drag = Drag.NONE;
    private double dragOffX, dragOffY;
    private Slider activeSlider;
    private Slider editing;
    private String editText = "";
    private boolean editError;
    private boolean dirty;
    /**
     * 最後に描画したときのマウス位置（GUI座標）。
     * マウスイベントの座標は環境によって描画と単位がずれることがあるため、
     * 当たり判定とドラッグはすべてこの値で行う。
     */
    private double lastMx = -1, lastMy = -1;

    public ConfigScreen(FlipConfig config, FlipTracker tracker, FlipHud hud) {
        super(Component.translatable("bazaarflip.gui.title"));
        this.config = config;
        this.tracker = tracker;
        this.hud = hud;
        build();
    }

    @Override
    protected void init() {
        super.init();
        open = true;
    }

    @Override
    public void removed() {
        open = false;
        if (dirty) config.save();
        super.removed();
    }

    private void build() {
        FlipCalculator.Settings s = config.calc;

        // ---- 列0: 基本（フリップの条件）
        Section modeSec = new Section("bazaarflip.gui.section.mode", 0);
        modeSec.rows.add(new Cycle("bazaarflip.gui.mode",
                () -> tr(BazaarFlipClient.modeKey(s.mode)),
                () -> s.mode = (s.mode == null ? FlipCalculator.FlipMode.BAZAAR : s.mode).next()));
        modeSec.rows.add(new Cycle("bazaarflip.gui.sort",
                () -> tr(BazaarFlipClient.sortKey(s.sortMode == null ? FlipCalculator.SortMode.PROFIT_PER_HOUR : s.sortMode)),
                () -> s.sortMode = (s.sortMode == null ? FlipCalculator.SortMode.PROFIT_PER_HOUR : s.sortMode).next()));
        sections.add(modeSec);

        Section filter = new Section("bazaarflip.gui.section.filter", 0);
        filter.rows.add(new Slider("bazaarflip.gui.budget", 100_000, 2_000_000_000, Scale.LOG, ConfigScreen::twoDigits,
                () -> s.budget, v -> s.budget = v, FlipResult::coins, InputParse::coins));
        // 売れ残り期間は「分」で持つ。0 = フィルタなし。7日まではスライダー、それ以上はキーボード入力で。
        filter.rows.add(new Slider("bazaarflip.gui.backlog", 0, 7 * 24 * 60, Scale.SQUARE, ConfigScreen::snapMinutes,
                () -> s.maxBacklogDays <= 0 ? 0 : s.maxBacklogDays * 1440,
                v -> s.maxBacklogDays = v <= 0 ? 0 : v / 1440.0,
                v -> v <= 0 ? off() : FlipResult.backlog(v / 1440.0),
                t -> { Double d = InputParse.days(t); return d == null ? null : d * 1440; }));
        // 買い注文が埋まる目安の上限（分で持つ）。0 = フィルタなし
        filter.rows.add(new Slider("bazaarflip.gui.buyfill", 0, 7 * 24 * 60, Scale.SQUARE, ConfigScreen::snapMinutes,
                () -> s.maxBuyFillDays <= 0 ? 0 : s.maxBuyFillDays * 1440,
                v -> s.maxBuyFillDays = v <= 0 ? 0 : v / 1440.0,
                v -> v <= 0 ? off() : FlipResult.backlog(v / 1440.0),
                t -> { Double d = InputParse.days(t); return d == null ? null : d * 1440; }));
        filter.rows.add(new Slider("bazaarflip.gui.minmargin", 0, 30, Scale.LINEAR, step(0.5),
                () -> s.minMarginPercent, v -> s.minMarginPercent = v, v -> String.format("%.1f%%", v), InputParse::plain));
        filter.rows.add(new Slider("bazaarflip.gui.minvolume", 0, 10_000, Scale.LINEAR, step(50),
                () -> s.minHourlyVolume, v -> s.minHourlyVolume = v, v -> FlipResult.coins(v) + "/h", InputParse::coins));
        filter.rows.add(new Slider("bazaarflip.gui.share", 1, 50, Scale.LINEAR, step(1),
                () -> s.volumeShare * 100, v -> s.volumeShare = v / 100.0, v -> String.format("%.0f%%", v), InputParse::plain));
        filter.rows.add(new Slider("bazaarflip.gui.tax", 1.0, 1.25, Scale.LINEAR, step(0.125),
                () -> s.taxRate * 100, v -> s.taxRate = v / 100.0, v -> String.format("%.3f%%", v), InputParse::plain));
        filter.rows.add(new Slider("bazaarflip.gui.minprice", 0, 1000, Scale.SQUARE, v -> v < 10 ? Math.round(v * 10) / 10.0 : Math.round(v),
                () -> s.minPrice, v -> s.minPrice = v, FlipResult::coins, InputParse::coins));
        filter.rows.add(new Toggle("bazaarflip.gui.enchants", () -> s.includeEnchantments, v -> s.includeEnchantments = v));
        sections.add(filter);

        Section limits = new Section("bazaarflip.gui.section.limits", 0);
        limits.rows.add(new Slider("bazaarflip.gui.maxoffers", 0, 50, Scale.LINEAR, step(1),
                () -> s.maxOffers, v -> s.maxOffers = (int) Math.round(v),
                v -> v <= 0 ? tr("bazaarflip.gui.unlimited") : String.valueOf((int) Math.round(v)), InputParse::plain));
        limits.rows.add(new Slider("bazaarflip.gui.maxitems", 0, 10_000_000, Scale.SQUARE, ConfigScreen::twoDigits,
                () -> s.maxItems, v -> s.maxItems = (long) Math.floor(v),
                v -> v <= 0 ? tr("bazaarflip.gui.unlimited") : String.format("%,d", (long) v), InputParse::coins));
        sections.add(limits);

        // ---- 列1: 表示（HUD・注文の通知）
        Section hudSec = new Section("bazaarflip.gui.section.hud", 1);
        hudSec.rows.add(new Toggle("bazaarflip.gui.hud", () -> config.hudEnabled, v -> config.hudEnabled = v));
        hudSec.rows.add(new Slider("bazaarflip.gui.hudlines", 1, 15, Scale.LINEAR, step(1),
                () -> config.hudLines, v -> config.hudLines = (int) Math.round(v),
                v -> String.valueOf((int) Math.round(v)), InputParse::plain));
        sections.add(hudSec);

        Section orders = new Section("bazaarflip.gui.section.orders", 1);
        orders.rows.add(new Toggle("bazaarflip.gui.notify_outbid", () -> config.notifyOutbid, v -> config.notifyOutbid = v));
        orders.rows.add(new Button("bazaarflip.gui.clear_orders", () -> {
            config.myOrders.clear();
            dirty = true;
        }));
        sections.add(orders);

        // ---- 列2: テンプレートとデータ
        Section presets = new Section("bazaarflip.gui.section.presets", 2);
        for (Preset preset : Preset.values()) {
            presets.rows.add(new Button("bazaarflip.gui.preset." + preset.name().toLowerCase(Locale.ROOT), () -> {
                preset.applyTo(s);
                dirty = true;
                tracker.recompute();
            }));
        }
        presets.rows.add(new Button("bazaarflip.gui.save_mine", () -> {
            config.templates.put("gui", FilterSet.from(s));
            dirty = true;
        }));
        presets.rows.add(new Button("bazaarflip.gui.apply_mine", () -> {
            FilterSet f = config.templates.get("gui");
            if (f != null) {
                f.applyTo(s);
                dirty = true;
                tracker.recompute();
            }
        }));
        sections.add(presets);

        Section data = new Section("bazaarflip.gui.section.data", 2);
        data.rows.add(new Slider("bazaarflip.gui.refresh", 10, 120, Scale.LINEAR, step(5),
                () -> config.refreshSeconds, v -> config.refreshSeconds = (int) Math.round(v),
                v -> (int) Math.round(v) + "s", t -> InputParse.plain(t.replace("s", ""))));
        data.rows.add(new Button("bazaarflip.gui.refresh_now", tracker::refresh));
        sections.add(data);
    }

    private static DoubleUnaryOperator step(double step) {
        return v -> Math.round(v / step) * step;
    }

    /** 有効数字2桁（例: 12,345,678 → 12,000,000）。 */
    private static double twoDigits(double v) {
        double mag = Math.pow(10, Math.floor(Math.log10(Math.max(v, 1))) - 1);
        return Math.round(v / mag) * mag;
    }

    /** 1時間未満は1分刻み、1日未満は5分刻み、それ以上は30分刻み。 */
    private static double snapMinutes(double m) {
        if (m < 60) return Math.round(m);
        if (m < 1440) return Math.round(m / 5) * 5;
        return Math.round(m / 30) * 30;
    }

    private static String off() {
        return Component.translatable("bazaarflip.backlog.off").getString();
    }

    // ---------------------------------------------------------------- 配置

    private int layoutWidth() {
        return COLS * COL_W + (COLS - 1) * COL_GAP;
    }

    private int columnX(int c) {
        return panelX + c * (COL_W + COL_GAP);
    }

    private List<Section> sectionsIn(int column) {
        List<Section> out = new ArrayList<>();
        for (Section sec : sections) if (sec.column == column) out.add(sec);
        return out;
    }

    /** 列の中身の高さ（一番長い列に合わせる）。 */
    private int columnBodyH() {
        int h = 0;
        for (int c = 0; c < COLS; c++) {
            h = Math.max(h, sectionsIn(c).size() * (MOD_H + 2));
        }
        return h + 8;
    }

    private int layoutHeight() {
        return HEADER_H + 4 + columnBodyH() + 14;
    }

    private boolean overPanel(double mx, double my) {
        if (inside(mx, my, panelX, panelY, layoutWidth(), layoutHeight())) return true;
        return openSec != null && inside(mx, my, detailX, detailY, WIDTH, detailH);
    }

    // ---------------------------------------------------------------- 描画

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        super.extractRenderState(g);
        Font font = Minecraft.getInstance().font;
        if (panelX < 0) panelX = Math.max(0, (this.width - layoutWidth()) / 2);
        int mx = g.mouseX(), my = g.mouseY();
        lastMx = mx;
        lastMy = my;
        updateDrag(mx, my);

        // HUD（移動用の枠つき）
        if (config.hudEnabled) {
            // 保存された位置が画面の外（解像度やGUIスケールが違う環境）にあると見えないので、画面内に戻す
            config.hudX = (int) clamp(config.hudX, 0, Math.max(0, this.width - FlipHud.WIDTH));
            config.hudY = (int) clamp(config.hudY, 0, Math.max(0, this.height - hud.height()));
            int hx = config.hudX, hy = config.hudY, hh = hud.height();
            hud.draw(g, hx, hy);
            boolean hover = inside(mx, my, hx, hy, FlipHud.WIDTH, hh) && !overPanel(mx, my);
            int border = drag == Drag.HUD || hover ? ACCENT : 0x80FFFFFF;
            outline(g, hx - 1, hy - 1, FlipHud.WIDTH + 2, hh + 2, border);
            if (hover || drag == Drag.HUD) {
                g.text(font, tr("bazaarflip.gui.hud_drag"), hx, hy + hh + 3, ACCENT);
            }
        }

        int x0 = panelX, y0 = panelY;
        int bodyH = columnBodyH();
        // タイトル
        g.fill(x0, y0, x0 + layoutWidth(), y0 + HEADER_H, HEADER_BG);
        g.fill(x0, y0 + HEADER_H - 1, x0 + layoutWidth(), y0 + HEADER_H, ACCENT);
        g.text(font, this.getTitle().getString(), x0 + PAD, y0 + 6, TEXT);
        String status = Component.translatable("bazaarflip.gui.matches", tracker.top(50).size()).getString();
        g.text(font, status, x0 + layoutWidth() - PAD - font.width(status), y0 + 6, ACCENT);

        // 列と、その中の項目（モジュール）
        int top = y0 + HEADER_H + 4;
        for (int c = 0; c < COLS; c++) {
            int cx = columnX(c);
            g.fill(cx, top, cx + COL_W, top + bodyH, PANEL_BG);
            int cy = top + 4;
            for (Section sec : sectionsIn(c)) {
                boolean active = sec == openSec;
                boolean hover = inside(mx, my, cx, cy, COL_W, MOD_H);
                int bg = active ? ACCENT_DIM : hover ? TRACK : SECTION_BG;
                g.fill(cx + 2, cy, cx + COL_W - 2, cy + MOD_H, bg);
                g.text(font, tr(sec.key) + "  ▸", cx + PAD, cy + 5, active ? TEXT : TEXT_DIM);
                cy += MOD_H + 2;
            }
        }
        g.text(font, tr("bazaarflip.gui.hint"), x0 + PAD, top + bodyH + 3, TEXT_DIM);

        // 詳細パネル（右クリック・クリックで開いた項目の設定）
        detailH = 0;
        if (openSec != null) {
            int dx = (int) clamp(columnX(openSec.column) + COL_W + COL_GAP, 0, Math.max(0, this.width - WIDTH));
            int dy = top;
            int rowsH = 0;
            for (Row r : openSec.rows) rowsH += r.height();
            int dh = DETAIL_HDR_H + rowsH + 8;
            detailX = dx;
            detailY = dy;
            detailH = dh;
            g.fill(dx, dy, dx + WIDTH, dy + dh, PANEL_BG);
            g.fill(dx, dy, dx + WIDTH, dy + DETAIL_HDR_H, HEADER_BG);
            g.fill(dx, dy + DETAIL_HDR_H - 1, dx + WIDTH, dy + DETAIL_HDR_H, ACCENT);
            g.text(font, tr(openSec.key), dx + PAD, dy + 5, TEXT);
            g.text(font, "×", dx + WIDTH - PAD - font.width("×"), dy + 5, TEXT_DIM);
            int y = dy + DETAIL_HDR_H;
            for (Row r : openSec.rows) {
                boolean hover = inside(mx, my, dx, y, WIDTH, r.height());
                if (hover) g.fill(dx, y, dx + WIDTH, y + r.height(), ROW_HOVER);
                r.draw(g, font, dx + PAD, y, WIDTH - PAD * 2, hover);
                y += r.height();
            }
        }
    }

    /** ドラッグ中は毎フレームマウス位置を反映する（mouseDragged が来ない環境でも動くように）。 */
    private void updateDrag(double mx, double my) {
        switch (drag) {
            case PANEL -> {
                panelX = (int) clamp(mx - dragOffX, 0, Math.max(0, this.width - layoutWidth()));
                panelY = (int) clamp(my - dragOffY, 0, Math.max(0, this.height - HEADER_H));
            }
            case HUD -> {
                config.hudX = (int) clamp(mx - dragOffX, 0, Math.max(0, this.width - FlipHud.WIDTH));
                config.hudY = (int) clamp(my - dragOffY, 0, Math.max(0, this.height - hud.height()));
                dirty = true;
            }
            case SLIDER -> {
                if (activeSlider != null) activeSlider.setFromMouse(mx, detailX + PAD, WIDTH - PAD * 2);
            }
            default -> { }
        }
    }

    // ---------------------------------------------------------------- 入力

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = lastMx >= 0 ? lastMx : event.x(), my = lastMy >= 0 ? lastMy : event.y();
        // 26.4 では左ボタンの番号が 0 とは限らないので isLeftMouse() / isRightMouse() で判定する
        if (event.isLeftMouse()) {
            handleClick(mx, my, false);
            return true;
        }
        if (event.isRightMouse()) {
            handleClick(mx, my, true);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    /** 右クリックなら、開いている項目をもう一度押したときに閉じる。左クリックは開くだけ。 */
    private void handleClick(double mx, double my, boolean right) {
        if (editing != null) commitEdit();

        if (inside(mx, my, panelX, panelY, layoutWidth(), HEADER_H)) {
            startDrag(Drag.PANEL, mx - panelX, my - panelY);
            return;
        }
        int top = panelY + HEADER_H + 4;
        for (int c = 0; c < COLS; c++) {
            int cx = columnX(c);
            int cy = top + 4;
            for (Section sec : sectionsIn(c)) {
                if (inside(mx, my, cx, cy, COL_W, MOD_H)) {
                    openSec = (right && sec == openSec) ? null : sec;
                    return;
                }
                cy += MOD_H + 2;
            }
        }

        if (openSec != null && inside(mx, my, detailX, detailY, WIDTH, detailH)) {
            // ヘッダーの「×」で閉じる
            if (my < detailY + DETAIL_HDR_H) {
                if (mx >= detailX + WIDTH - 24) openSec = null;
                return;
            }
            int y = detailY + DETAIL_HDR_H;
            for (Row r : openSec.rows) {
                if (inside(mx, my, detailX, y, WIDTH, r.height())) {
                    if (r instanceof Slider sl) {
                        if (sl.valueHit(mx, my, detailX + PAD, y, WIDTH - PAD * 2)) {
                            startEdit(sl);
                        } else {
                            sl.setFromMouse(mx, detailX + PAD, WIDTH - PAD * 2);
                            activeSlider = sl;
                            startDrag(Drag.SLIDER, 0, 0);
                        }
                    } else {
                        r.click();
                    }
                    return;
                }
                y += r.height();
            }
            return;
        }
        if (overPanel(mx, my)) return;

        if (config.hudEnabled && inside(mx, my, config.hudX, config.hudY, FlipHud.WIDTH, hud.height())) {
            startDrag(Drag.HUD, mx - config.hudX, my - config.hudY);
        }
    }

    private void startDrag(Drag d, double offX, double offY) {
        drag = d;
        dragOffX = offX;
        dragOffY = offY;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (drag != Drag.NONE) return true; // 位置の反映は描画ごとに updateDrag で行う
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.isLeftMouse()) {
            endDrag();
            return true;
        }
        return super.mouseReleased(event);
    }

    private void endDrag() {
        drag = Drag.NONE;
        activeSlider = null;
    }

    @Override
    public boolean mouseScrolled(double rawX, double rawY, double scrollX, double scrollY) {
        double mx = lastMx >= 0 ? lastMx : rawX, my = lastMy >= 0 ? lastMy : rawY;
        if (openSec != null) {
            int y = detailY + DETAIL_HDR_H;
            for (Row r : openSec.rows) {
                if (r instanceof Slider sl && inside(mx, my, detailX, y, WIDTH, r.height())) {
                    sl.nudge(scrollY > 0 ? 1 : -1);
                    return true;
                }
                y += r.height();
            }
        }
        return super.mouseScrolled(rawX, rawY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (editing != null) {
            int key = event.key();
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                commitEdit();
            } else if (key == InputConstants.KEY_ESCAPE) { // Esc は入力の取り消しだけ（画面は閉じない）
                editing = null;
            } else if (key == InputConstants.KEY_BACKSPACE) {
                if (!editText.isEmpty()) editText = editText.substring(0, editText.length() - 1);
                editError = false;
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (editing != null) {
            String c = event.codepointAsString();
            if (editText.length() < 16 && c.matches("[0-9.,%a-zA-Z+-]")) {
                editText += c;
                editError = false;
            }
            return true;
        }
        return super.charTyped(event);
    }

    private void startEdit(Slider sl) {
        editing = sl;
        editText = "";
        editError = false;
    }

    private void commitEdit() {
        Slider sl = editing;
        if (sl == null) return;
        if (editText.isBlank()) {
            editing = null;
            return;
        }
        Double v = sl.parser.apply(editText);
        if (v == null) {
            editError = true; // 入力欄を赤くして、そのまま編集を続けてもらう
            return;
        }
        sl.applyTyped(v);
        editing = null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void changed() {
        dirty = true;
        tracker.recompute();
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static void outline(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    private static String tr(String key) {
        return Component.translatable(key).getString();
    }

    // ---------------------------------------------------------------- 部品

    /** 列に並ぶ項目（モジュール）。クリックすると、中の設定（rows）が詳細パネルに出る。 */
    private static final class Section {
        final String key;
        final int column;
        final List<Row> rows = new ArrayList<>();

        Section(String key, int column) {
            this.key = key;
            this.column = column;
        }
    }

    private abstract class Row {
        final String key;

        Row(String key) {
            this.key = key;
        }

        int height() {
            return 16;
        }

        abstract void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, boolean hover);

        void click() {
        }
    }

    private final class Toggle extends Row {
        final BooleanSupplier get;
        final Consumer<Boolean> set;

        Toggle(String key, BooleanSupplier get, Consumer<Boolean> set) {
            super(key);
            this.get = get;
            this.set = set;
        }

        @Override
        void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, boolean hover) {
            g.text(font, tr(key), x, y + 4, TEXT);
            boolean on = get.getAsBoolean();
            int sx = x + w - 22, sy = y + 4;
            g.fill(sx, sy, sx + 22, sy + 9, on ? ACCENT_DIM : OFF);
            int knob = on ? sx + 13 : sx + 1;
            g.fill(knob, sy + 1, knob + 8, sy + 8, on ? ACCENT : TEXT_DIM);
        }

        @Override
        void click() {
            set.accept(!get.getAsBoolean());
            changed();
        }
    }

    private final class Button extends Row {
        final Runnable action;

        Button(String key, Runnable action) {
            super(key);
            this.action = action;
        }

        @Override
        void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, boolean hover) {
            g.fill(x, y + 2, x + w, y + 14, hover ? ACCENT_DIM : TRACK);
            String label = tr(key);
            g.text(font, label, x + (w - font.width(label)) / 2, y + 4, TEXT);
        }

        @Override
        void click() {
            action.run();
        }
    }

    /** クリックするたびに次の選択肢へ切り替わる行。 */
    private final class Cycle extends Row {
        final java.util.function.Supplier<String> label;
        final Runnable next;

        Cycle(String key, java.util.function.Supplier<String> label, Runnable next) {
            super(key);
            this.label = label;
            this.next = next;
        }

        @Override
        void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, boolean hover) {
            g.text(font, tr(key), x, y + 4, TEXT);
            String v = "◀ " + label.get() + " ▶";
            g.text(font, v, x + w - font.width(v), y + 4, ACCENT);
        }

        @Override
        void click() {
            next.run();
            changed();
        }
    }

    private enum Scale { LINEAR, LOG, SQUARE }

    private final class Slider extends Row {
        final double min, max;
        final Scale scale;
        final DoubleUnaryOperator snap;
        final DoubleSupplier get;
        final DoubleConsumer set;
        final DoubleFunction<String> fmt;
        final Function<String, Double> parser;

        Slider(String key, double min, double max, Scale scale, DoubleUnaryOperator snap,
               DoubleSupplier get, DoubleConsumer set, DoubleFunction<String> fmt, Function<String, Double> parser) {
            super(key);
            this.min = min;
            this.max = max;
            this.scale = scale;
            this.snap = snap;
            this.get = get;
            this.set = set;
            this.fmt = fmt;
            this.parser = parser;
        }

        @Override
        int height() {
            return 22;
        }

        double toFraction(double v) {
            v = clamp(v, min, max);
            return switch (scale) {
                case LOG -> Math.log(v / min) / Math.log(max / min);
                case SQUARE -> Math.sqrt((v - min) / (max - min));
                case LINEAR -> (v - min) / (max - min);
            };
        }

        double fromFraction(double f) {
            f = clamp(f, 0, 1);
            return switch (scale) {
                case LOG -> min * Math.pow(max / min, f);
                case SQUARE -> min + f * f * (max - min);
                case LINEAR -> min + f * (max - min);
            };
        }

        void apply(double v) {
            double nv = clamp(snap.applyAsDouble(clamp(v, min, max)), min, max);
            if (nv != get.getAsDouble()) {
                set.accept(nv);
                changed();
            }
        }

        /** キーボード入力はスライダーの最大値を超えてもよい（最小値だけ守る）。 */
        void applyTyped(double v) {
            set.accept(Math.max(min, v));
            changed();
        }

        void setFromMouse(double mx, int x, int w) {
            apply(fromFraction((mx - x) / w));
        }

        void nudge(int dir) {
            double v = get.getAsDouble();
            double snapped = v;
            // 丸めで動かないときは、さらに先へ進める
            for (int i = 1; snapped == v && i <= 50; i++) {
                snapped = clamp(snap.applyAsDouble(fromFraction(toFraction(v) + dir * i / 50.0)), min, max);
            }
            if (snapped != v) {
                set.accept(snapped);
                changed();
            }
        }

        /** 右上の数値部分をクリックしたか。 */
        boolean valueHit(double mx, double my, int x, int y, int w) {
            Font font = Minecraft.getInstance().font;
            int vw = Math.max(40, font.width(fmt.apply(get.getAsDouble())) + 6);
            return my < y + 13 && mx >= x + w - vw;
        }

        @Override
        void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, boolean hover) {
            double v = get.getAsDouble();
            g.text(font, tr(key), x, y + 3, TEXT);
            if (editing == this) {
                boolean blink = (System.currentTimeMillis() / 500) % 2 == 0;
                String shown = editText + (blink ? "_" : " ");
                int bw = Math.max(50, font.width(shown) + 6);
                g.fill(x + w - bw, y + 1, x + w, y + 12, editError ? ERROR : ACCENT);
                g.fill(x + w - bw + 1, y + 2, x + w - 1, y + 11, INPUT_BG);
                g.text(font, shown, x + w - bw + 3, y + 3, editError ? ERROR : TEXT);
            } else {
                String val = fmt.apply(v);
                int vx = x + w - font.width(val);
                g.text(font, val, vx, y + 3, ACCENT);
                if (hover) g.fill(vx, y + 12, x + w, y + 13, ACCENT_DIM); // クリックで入力できる目印
            }
            int by = y + 15;
            g.fill(x, by, x + w, by + 3, TRACK);
            int fillW = (int) Math.round(toFraction(v) * w);
            g.fill(x, by, x + fillW, by + 3, ACCENT);
            int kx = x + fillW;
            g.fill(kx - 2, by - 2, kx + 2, by + 5, activeSlider == this ? TEXT : ACCENT);
        }
    }
}
