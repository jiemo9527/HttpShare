package io.github.jiemo9527.httpshare.mcp;

import org.json.JSONException;
import org.json.JSONObject;

/** Android 的 org.json 抛受检异常；键值都是本地常量时用这个构造，避免到处 try/catch。 */
public final class Json {

    private Json() {
    }

    public static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i + 1 < kv.length; i += 2) {
                o.put((String) kv[i], kv[i + 1]);
            }
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return o;
    }
}
