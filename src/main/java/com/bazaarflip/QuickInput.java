package com.bazaarflip;

import com.bazaarflip.core.PlainText;
import com.bazaarflip.core.FlipCalculator;
import com.bazaarflip.core.Product;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Bazaar で注文の数量・価格を入れる看板の画面に、補助ボタンを付ける。
 * ボタンは入力欄に数字を入れるだけで、注文は出さない（確定は看板の Done を押す）。
 * 品目は、看板の直前に開いていた /bz の品目画面から判断する。
 * 品目が分からないとき、看板が数量・価格の入力でないときは、何も付けない。
 */
public final class QuickInput {
    private static final long RECENT_MILLIS = 5 * 60_000L;
    private static final int BUTTON_W = 104;
    private static final int BUTTON_H = 20;
    private static final int GAP = 4;
    private static final int COLOR_HEADER = 0xFFFFFFFF;
    private static final int COLOR_NOTE = 0xFFAAAAAA;

    // 直前に開いた品目の画面の品目。数量を選ぶ画面は品目名を含まないので、それより前の品目を覚えておく。
    private static String lastProductId;
    private static long lastProductAt;
    // 直前に開いた画面の名前（ログ用）
    private static List<String> lastNames = new ArrayList<>();
    // ボタンを付けた看板（同じ画面に二重に付けないため）
    private static final Set<Screen> ATTACHED = Collections.newSetFromMap(new WeakHashMap<>());

    private QuickInput() {
    }

    public static void register(FlipConfig config, FlipTracker tracker) {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof AbstractContainerScreen<?> cs) {
                if (!ManageOrdersSync.isManageOrders(cs)) {
                    List<String> names = new ArrayList<>();
                    Product p = productOf(cs, tracker, names);
                    lastNames = names;
                    if (p != null) {
                        lastProductId = p.id();
                        lastProductAt = System.currentTimeMillis();
                    }
                }
            } else if (screen instanceof AbstractSignEditScreen) {
                attach(screen, width, height, config, tracker);
            }
        });
    }

    private static void attach(Screen screen, int width, int height, FlipConfig config, FlipTracker tracker) {
        if (!ATTACHED.add(screen)) return;
        String mode = prompt(screen);
        if (mode == null) return;
        Product p = currentProduct(tracker);
        if (p == null) {
            BazaarFlipClient.LOGGER.info("補助ボタン: 看板は{}ですが、5分以内に開いた品目の画面がありませんでした（直前の画面の名前: {}）",
                    mode, String.join(", ", lastNames));
            return;
        }

        boolean amount = mode.equals("amount");
        List<String[]> items = amount ? amountItems(p, config) : priceItems(p);
        if (items.isEmpty()) return;

        int x = width - BUTTON_W - 8;
        int top = height / 2 - 40;
        for (int i = 0; i < items.size(); i++) {
            String label = items.get(i)[0];
            String value = items.get(i)[1];
            Button button = Button.builder(Component.literal(label), btn -> fill(screen, value))
                    .bounds(x, top + i * (BUTTON_H + GAP), BUTTON_W, BUTTON_H)
                    .build();
            Screens.getWidgets(screen).add(button);
        }
        BazaarFlipClient.LOGGER.info("補助ボタン: 看板は{}、品目は{}、ボタン{}個を付けました", mode, p.displayName(), items.size());

        Font font = screen.getFont();
        String head = (amount ? "数量: " : "価格: ") + p.displayName();
        ScreenEvents.afterExtract(screen).register((s, g) -> {
            g.text(font, head, x, top - 24, COLOR_HEADER);
            g.text(font, "入力欄に入るだけです。確定は Done", x, top - 12, COLOR_NOTE);
        });
    }

    /** 直前に開いた品目の画面の品目を、いまの値で返す。5分より前なら null。 */
    private static Product currentProduct(FlipTracker tracker) {
        if (lastProductId == null || System.currentTimeMillis() - lastProductAt > RECENT_MILLIS) return null;
        for (Product p : tracker.products()) {
            if (p.id().equals(lastProductId)) return p;
        }
        return null;
    }

    /** 看板の行に「数量」「価格」の案内があるかを見る。なければ null。 */
    private static String prompt(Screen screen) {
        for (GuiEventListener child : screen.children()) {
            if (!(child instanceof EditBox box)) continue;
            String v = PlainText.strip(box.getValue());
            if (v.contains("Enter amount")) return "amount";
            if (v.toLowerCase(Locale.ROOT).contains("price")) return "price";
        }
        return null;
    }

    /**
     * 画面のアイテムから品目を探す。プレイヤーの持ち物は見ない（持ち物に別の品目があると一つに決まらないため）。
     * 品目が一つに決まらないときは null。読んだ名前は names に入れる（ログ用）。
     */
    private static Product productOf(AbstractContainerScreen<?> cs, FlipTracker tracker, List<String> names) {
        Product found = null;
        for (Slot slot : cs.getMenu().slots) {
            if (slot.container instanceof Inventory) continue;
            ItemStack st = slot.getItem();
            if (st.isEmpty()) continue;
            String name = PlainText.strip(st.getHoverName().getString()).trim();
            if (name.startsWith("BUY ") || name.startsWith("SELL ")) continue;
            if (names.size() < 12 && !names.contains(name)) names.add(name);
            Product p = byName(tracker, name);
            if (p == null) continue;
            if (found != null && !found.id().equals(p.id())) return null;
            found = p;
        }
        return found;
    }

    private static Product byName(FlipTracker tracker, String name) {
        for (Product p : tracker.products()) {
            if (p.displayName().equalsIgnoreCase(name)) return p;
        }
        return null;
    }

    private static List<String[]> amountItems(Product p, FlipConfig config) {
        List<String[]> out = new ArrayList<>();
        if (p.topBuyOrder() > 0) {
            long qty = Math.min(FlipCalculator.MAX_ORDER_SIZE,
                    (long) Math.floor(config.calc.budget / p.topBuyOrder()));
            if (qty >= 1) out.add(new String[]{"予算で買う数 " + qty, Long.toString(qty)});
        }
        out.add(new String[]{"1", "1"});
        out.add(new String[]{"64", "64"});
        return out;
    }

    private static final double EPS = 1e-9;

    /**
     * 価格のボタン。即買い・即売りになる価格のボタンは出さない。
     * 買い注文は一番安い売り注文より低く、売り注文は一番高い買い注文より高くする。
     */
    private static List<String[]> priceItems(Product p) {
        List<String[]> out = new ArrayList<>();
        double top = p.topBuyOrder();
        double low = p.lowestSellOffer();
        if (top > 0) {
            double outbid = top + 0.1;
            if (low <= 0 || outbid < low - EPS) {
                out.add(new String[]{"買 1位 " + price(outbid), price(outbid)});
            }
            if (low <= 0 || top < low - EPS) {
                out.add(new String[]{"買 同値 " + price(top), price(top)});
            }
        }
        if (low > 0) {
            double under = low - 0.1;
            if (under > 0 && (top <= 0 || under > top + EPS)) {
                out.add(new String[]{"売 最安 " + price(under), price(under)});
            }
            if (top <= 0 || low > top + EPS) {
                out.add(new String[]{"売 同値 " + price(low), price(low)});
            }
        }
        return out;
    }

    /** 価格の表示（10未満は小数2桁、それ以外は小数1桁。末尾の0は消す）。 */
    static String price(double v) {
        String s = String.format(Locale.US, v >= 10 ? "%.1f" : "%.2f", v);
        if (s.contains(".")) {
            s = s.replaceAll("0+$", "");
            if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** 看板の入力欄に値を入れる。フォーカス中の行、なければ空の最初の行。 */
    private static void fill(Screen screen, String value) {
        EditBox target = null;
        for (GuiEventListener child : screen.children()) {
            if (!(child instanceof EditBox box)) continue;
            if (box.isFocused()) {
                target = box;
                break;
            }
            if (target == null && box.getValue().isEmpty()) target = box;
        }
        if (target != null) target.setValue(value);
    }
}
