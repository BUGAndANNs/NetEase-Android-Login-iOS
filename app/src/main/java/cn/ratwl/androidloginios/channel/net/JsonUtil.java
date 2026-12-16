package cn.ratwl.androidloginios.channel.net;

import org.json.JSONArray;
import org.json.JSONObject;

/** org.json 安全构造工具：put 在编译期声明 throws JSONException，这里统一吞掉。 */
public final class JsonUtil {

    private JsonUtil() {}

    /** 从 key/value 对构造 JSONObject（kv 必须成对）。 */
    public static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            try { o.put(String.valueOf(kv[i]), kv[i + 1]); } catch (Throwable ignored) {}
        }
        return o;
    }

    /** 对已有 JSONObject 安全 put，并返回自身以便链式调用。 */
    public static JSONObject put(JSONObject o, String key, Object value) {
        try { o.put(key, value); } catch (Throwable ignored) {}
        return o;
    }

    /** 对已有 JSONArray 安全 put。 */
    public static JSONArray add(JSONArray a, Object value) {
        try { a.put(value); } catch (Throwable ignored) {}
        return a;
    }
}
