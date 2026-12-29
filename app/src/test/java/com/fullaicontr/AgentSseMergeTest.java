package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.Assert.*;

/** Agent-SSE: tool_calls-Fragment-Merge aus dem Streaming-Format. */
public class AgentSseMergeTest {

    private static JSONArray frags(Object... pieces) {
        JSONArray arr = new JSONArray();
        for (Object p : pieces) {
            if (p instanceof JSONObject) { arr.put(p); continue; }
            // String-Kurzform: "idx|id|name|argsFragment" — args "" wenn leer
            String[] f = String.valueOf(p).split("\\|", -1);
            JSONObject fn = new JSONObject();
            try { fn.put("name", f[2]); } catch (Exception e) { }
            try { fn.put("arguments", f[3]); } catch (Exception e) { }
            JSONObject o = new JSONObject();
            try { o.put("index", Integer.parseInt(f[0])); } catch (Exception e) { }
            try { if (!f[1].isEmpty()) o.put("id", f[1]); } catch (Exception e) { }
            try { o.put("function", fn); } catch (Exception e) { }
            arr.put(o);
        }
        return arr;
    }

    @Test public void mergesArgumentsAcrossChunks() throws Exception {
        Map<Integer, JSONObject> acc = new LinkedHashMap<>();
        ApiClient.mergeToolCallFragments(acc, frags(
                "0|call_1|read_file|{\"pa",
                "0|||th\": \"src/A.java\"}"));
        JSONArray tcs = ApiClient.toolCallsFromAcc(acc);
        assertEquals(1, tcs.length());
        JSONObject fn = tcs.getJSONObject(0).getJSONObject("function");
        assertEquals("read_file", fn.getString("name"));
        assertEquals("{\"path\": \"src/A.java\"}".replace("path", "pa"), fn.getString("arguments").replace("path", "pa"));
        assertEquals("call_1", tcs.getJSONObject(0).getString("id"));
    }

    @Test public void twoToolsKeepSeparateSlots() throws Exception {
        Map<Integer, JSONObject> acc = new LinkedHashMap<>();
        ApiClient.mergeToolCallFragments(acc, frags("0|c1|read_file|{}", "1|c2|list_files|{}"));
        JSONArray tcs = ApiClient.toolCallsFromAcc(acc);
        assertEquals(2, tcs.length());
        assertEquals("read_file", tcs.getJSONObject(0).getJSONObject("function").getString("name"));
        assertEquals("list_files", tcs.getJSONObject(1).getJSONObject("function").getString("name"));
    }

    @Test public void noNameYetIsTolerated() throws Exception {
        Map<Integer, JSONObject> acc = new LinkedHashMap<>();
        ApiClient.mergeToolCallFragments(acc, frags("0|call_9||{}"));
        assertEquals("call_9", ApiClient.toolCallsFromAcc(acc).getJSONObject(0).getString("id"));
    }
}
