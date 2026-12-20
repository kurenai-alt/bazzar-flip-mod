package com.bazaarflip;

import com.bazaarflip.core.FlipCalculator;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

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

    public static FlipConfig load() {
        try {
            if (Files.exists(PATH)) {
                FlipConfig c = GSON.fromJson(Files.readString(PATH), FlipConfig.class);
                if (c != null) {
                    if (c.calc == null) c.calc = new FlipCalculator.Settings();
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
