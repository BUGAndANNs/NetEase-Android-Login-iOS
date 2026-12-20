package cn.ratwl.androidloginios.xposed;

import org.json.JSONArray;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * 三端字段，和 netease-mumu 的老 HOOK 方案一致：
 * optBoolean("select_platform", ...) → true，
 * optJSONArray("select_platforms") → [1, 2, 8]（1 Android / 2 iOS / 8 模拟器）。
 * 只挂这两个方法；第五人格切号弹三端的问题改走渠道分流（dwrg → netease.wyzymnqsd_cps_dev）。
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
