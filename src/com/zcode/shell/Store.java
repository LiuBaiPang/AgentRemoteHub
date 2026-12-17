package com.zcode.shell;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 配置存储：远程地址列表、开关、标签页状态（全部仅存本机） */
public class Store {

    public static class Entry {
        public String name;
        public String url;

        public Entry(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    private final SharedPreferences sp;

    public Store(Context c) {
        sp = c.getSharedPreferences("zcode_shell", Context.MODE_PRIVATE);
    }

    // ---------- 远程地址列表 ----------
    public List<Entry> list() {
        List<Entry> out = new ArrayList<>();
        String raw = sp.getString("urls", "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                // 逐条容错：单条坏数据不拖垮整个列表
                try {
                    JSONObject o = arr.getJSONObject(i);
                    String u = o.optString("url", "");
                    if (!u.isEmpty()) {
                        String n = o.optString("name", "");
                        if (n.isEmpty()) n = u;
                        out.add(new Entry(n, u));
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 同步写盘（commit），返回是否真正落盘成功 */
    public boolean saveList(List<Entry> list) {
        JSONArray arr = new JSONArray();
        for (Entry e : list) {
            JSONObject o = new JSONObject();
            try {
                o.put("name", e.name == null ? "" : e.name);
                o.put("url", e.url == null ? "" : e.url);
            } catch (JSONException ignored) {
            }
            arr.put(o);
        }
        return sp.edit().putString("urls", arr.toString()).commit();
    }

    /** 诊断用：存储里的原始 JSON */
    public String rawDump() {
        return sp.getString("urls", "[]");
    }

    public int activeEntry() {
        return sp.getInt("active_entry", 0);
    }

    public void setActiveEntry(int i) {
        sp.edit().putInt("active_entry", i).apply();
    }

    // ---------- 开关 ----------
    public boolean lockEnabled() {
        return sp.getBoolean("lock", true);
    }

    public void setLockEnabled(boolean b) {
        sp.edit().putBoolean("lock", b).apply();
    }

    public boolean keepAlive() {
        return sp.getBoolean("keepalive", false);
    }

    public void setKeepAlive(boolean b) {
        sp.edit().putBoolean("keepalive", b).apply();
    }

    public boolean desktopUA() {
        return sp.getBoolean("desktop_ua", false);
    }

    public void setDesktopUA(boolean b) {
        sp.edit().putBoolean("desktop_ua", b).apply();
    }

    // ---------- 标签页状态 ----------
    public String tabsJson() {
        return sp.getString("tabs", "[]");
    }

    public void setTabsJson(String s) {
        sp.edit().putString("tabs", s).apply();
    }

    public int activeTab() {
        return sp.getInt("active_tab", 0);
    }

    public void setActiveTab(int i) {
        sp.edit().putInt("active_tab", i).apply();
    }
}
