package com.bazaarflip;

import com.bazaarflip.core.MyOrder;
import com.bazaarflip.core.OrderSync;
import com.bazaarflip.core.Product;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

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

    private static boolean isManageOrders(AbstractContainerScreen<?> cs) {
        return cs.getTitle().getString().contains("Manage Orders");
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
            String lore = loreText(st);
            boolean buy = lore.contains("Buy Order");
            boolean sell = lore.contains("Sell Offer");
            if (!buy && !sell) continue;
            orderItems++;
            String id = nameToId.get(st.getHoverName().getString().trim().toLowerCase(Locale.ROOT));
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

    private static String loreText(ItemStack st) {
        ItemLore lore = st.get(DataComponents.LORE);
        if (lore == null) return "";
        StringBuilder sb = new StringBuilder();
        for (Component c : lore.lines()) sb.append(c.getString()).append('\n');
        return sb.toString();
    }
}
