package cn.ratwl.androidloginios.xposed;

import org.json.JSONArray;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * 三端字段：与 netease-mumu 的「老 HOOK 方案」一致。
 *
 * <p>{@code JSONObject.optBoolean("select_platform", ...)} 固定返回 {@code true}；
 * {@code optJSONArray("select_platforms")} 固定返回 {@code [1, 2, 8]}
 * （1=Android、2=iOS、8=模拟器）。</p>
 *
 * <p><b>v5.32 精简：</b>只挂这两个方法，不再 hook {@code getBoolean} / 两参数
 * {@code optBoolean}、不再装 mpay 兜底、不再有按游戏的固定 PC 分流。
 * 第五人格切账号弹三端的问题，改由上游的渠道分流解决（dwrg 走
 * {@code netease.wyzymnqsd_cps_dev} 渠道）。</p>
 */
public final class JsonHook {

    private static final String FIELD_PLATFORM = "select_platform";
    private static final String FIELD_PLATFORMS = "select_platforms";

    private static boolean installed;

    private JsonHook() {
    }

    public static void install(ClassLoader classLoader) {
        if (installed) {
            return;
        }
        try {
            Class<?> jsonObject = XposedHelpers.findClass("org.json.JSONObject", classLoader);

            XposedHelpers.findAndHookMethod(jsonObject, "optBoolean",
                    String.class, boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length < 1) {
                                return;
                            }
                            if (FIELD_PLATFORM.equals(String.valueOf(param.args[0]))) {
                                param.setResult(Boolean.TRUE);
                                Diag.hit("json");
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(jsonObject, "optJSONArray",
                    String.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length < 1) {
                                return;
                            }
                            if (FIELD_PLATFORMS.equals(String.valueOf(param.args[0]))) {
                                JSONArray array = new JSONArray();
                                array.put(1);
                                array.put(2);
                                array.put(8);
                                param.setResult(array);
                                Diag.hit("json");
                            }
                        }
                    });

            installed = true;
            HookLogger.mark(HookLogger.KEY_JSON, true, null);
            HookLogger.log("JsonHook 已安装（select_platform → true, select_platforms → [1,2,8]）");
        } catch (Throwable t) {
            HookLogger.mark(HookLogger.KEY_JSON, false, String.valueOf(t));
            HookLogger.log("JsonHook 安装失败: " + t);
        }
    }
}
