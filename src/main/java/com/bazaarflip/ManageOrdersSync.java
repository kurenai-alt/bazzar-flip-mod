package com.bazaarflip;

import com.bazaarflip.core.PlainText;
import com.bazaarflip.core.MyOrder;
import com.bazaarflip.core.OrderSync;
import com.bazaarflip.core.Product;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * /bz の「Manage Orders」画面を開いたとき、そこに並んでいる注文を読み取って登録と照合する。
 * 読み取るだけで、注文の出し入れや操作は一切しない。登録から消すのは、画面に無くなった注文だけ。
 */
public final class ManageOrdersSync {
    private static final int WAIT_TICKS = 10;

    private final FlipConfig config;
    private final FlipTracker tracker;
    /** いま見ている画面（開いてから WAIT_TICKS 待って読む）。 */
    private Screen pending;
    private int pendingTicks;
    /** 同期済みの画面。同じ画面を開いている間は二度読まない。 */
    private Screen done;

    public ManageOrdersSync(FlipConfig config, FlipTracker tracker) {
        this.config = config;
        this.tracker = tracker;
    }

    public void tick(Minecraft client) {
        Screen s = client.gui.screen();
        if (!(s instanceof AbstractContainerScreen<?> cs) || !isManageOrders(cs)) {
            pending = null;
            done = null;
            return;
        }
        if (s == done) return;
        if (s != pending) {
            pending = s;
            pendingTicks = 0;
        }
        if (++pendingTicks < WAIT_TICKS) return;
        done = s;
        sync(client, cs);
    }

    /** 注文の一覧画面。実際の表示は「Co-op Bazaar Orders」だったので、「Bazaar Orders」を含むものを対象にする。 */
    static boolean isManageOrders(AbstractContainerScreen<?> cs) {
        String title = PlainText.strip(cs.getTitle().getString());
        return title.contains("Bazaar Orders") || title.contains("Manage Orders");
    }

    private void sync(Minecraft client, AbstractContainerScreen<?> cs) {
        if (config.myOrders.isEmpty()) return;
        Map<String, String> nameToId = new HashMap<>();
        for (Product p : tracker.products()) nameToId.put(p.displayName().toLowerCase(Locale.ROOT), p.id());

        Set<String> seen = new HashSet<>();
        int orderItems = 0;
        for (Slot slot : cs.getMenu().slots) {
            ItemStack st = slot.getItem();
            if (st.isEmpty()) continue;
            // 注文の項目名は「BUY 商品名」または「SELL 商品名」（スクリーンショットで確認）
            String name = PlainText.strip(st.getHoverName().getString()).trim();
            boolean sell;
            String product;
            if (name.startsWith("BUY ")) {
                sell = false;
                product = name.substring(4);
            } else if (name.startsWith("SELL ")) {
                sell = true;
                product = name.substring(5);
            } else {
                continue;
            }
            orderItems++;
            String id = nameToId.get(product.trim().toLowerCase(Locale.ROOT));
            if (id != null) seen.add(OrderSync.key(id, sell));
        }
        if (orderItems == 0) {
            BazaarFlipClient.LOGGER.info("Manage Orders: 注文を読めなかったので同期しませんでした");
            return;
        }
        int removed = OrderSync.removeMissing(config.myOrders, seen);
        if (removed > 0) {
            config.save();
            if (client.player != null) {
                client.player.sendSystemMessage(Component.literal("[Bazaar Flip] 画面にない注文を" + removed
                        + "件、登録から外しました（残り " + config.myOrders.size() + "件）"));
            }
        }
    }
}
