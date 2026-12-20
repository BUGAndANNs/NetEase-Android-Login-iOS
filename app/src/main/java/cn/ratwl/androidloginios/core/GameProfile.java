package cn.ratwl.androidloginios.core;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 适配游戏清单，也是框架限定模式下的注入白名单。
 * 不在表里的包一律不注入。只按包名匹配，不绑游戏版本；新游戏验证过就在这里 register 一行，
 * 界面「适配范围」会跟着显示。
 */
public final class GameProfile {

    private static final Map<String, GameProfile> GAMES = new LinkedHashMap<>();

    /** 光·遇。 */
    public static final GameProfile SKY = new GameProfile(
            "com.netease.sky", "光·遇", true, true);

    /** 第五人格。 */
    public static final GameProfile IDV = new GameProfile(
            "com.netease.dwrg", "第五人格", true, true);

    /**
     * 猫和老鼠。v5.21 双路实测：面具直连（通用 MuMu 伪装）与 Dual Space 框架均可用。
     * 登录桥本就不依赖这张表（gameId 自动回填 + GM 桥运行时探测），加进来是为了让
     * 框架限定注入与「适配范围」卡片也认它。
     */
    public static final GameProfile TOM = new GameProfile(
            "com.netease.tom", "猫和老鼠", true, true);

    /**
     * 明日之后（官方包 com.netease.mrzh）。v9.2 加入：默认南一框架模式下固定 iOS
     * （{@link cn.ratwl.androidloginios.xposed.FrameworkCompatHook} 挂
     * {@code SdkNetease.getPlatform() → "ios"}）；上游方案下走渠道
     * {@code netease.wyzymnqsd_cps_dev}。
     */
    public static final GameProfile MRZH = new GameProfile(
            "com.netease.mrzh", "明日之后", true, true);

    static {
        register(SKY);
        register(IDV);
        register(TOM);
        register(MRZH);
    }

    public final String packageName;
    public final String label;
    /** 是否伪装 MuMu 设备标识（ro.build.id → V417IR）。 */
    public final boolean fakeBuildId;
    /** 是否伪装 MuMu 渠道（netease.mumu2_free_dev）。 */
    public final boolean mumuChannel;

    private GameProfile(String packageName, String label,
                        boolean fakeBuildId, boolean mumuChannel) {
        this.packageName = packageName;
        this.label = label;
        this.fakeBuildId = fakeBuildId;
        this.mumuChannel = mumuChannel;
    }

    private static void register(GameProfile profile) {
        GAMES.put(profile.packageName, profile);
    }

    /** 已适配的游戏列表（顺序固定：光·遇、第五人格、猫和老鼠、明日之后）。 */
    public static Collection<GameProfile> all() {
        return Collections.unmodifiableCollection(GAMES.values());
    }

    public static GameProfile find(String packageName) {
        return packageName == null ? null : GAMES.get(packageName);
    }

    /** 是否是本模块适配的包名。 */
    public static boolean isSupported(String packageName) {
        return find(packageName) != null;
    }
}
