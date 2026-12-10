package com.zcode.shell;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 自动更新检查：查询 GitHub Releases 最新版本，与本地 versionName 比较。
 * 网络在后台线程执行，结果回调到主线程；任何失败静默忽略（不打扰用户）。
 */
public final class UpdateChecker {

    public interface Callback {
        void onResult(boolean hasUpdate, String latestVersion, String releaseUrl, String notes);
    }

    private static final String API_URL =
            "https://api.github.com/repos/LiuBaiPang/AgentRemoteHub/releases/latest";

    private UpdateChecker() {
    }

    public static void check(final Activity activity, final Callback callback) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean has = false;
                String ver = "", url = "", notes = "";
                try {
                    String local = localVersion(activity);
                    HttpURLConnection conn = (HttpURLConnection) new URL(API_URL).openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "RemoteAgentHub");
                    if (conn.getResponseCode() == 200) {
                        String body = readAll(conn.getInputStream());
                        JSONObject o = new JSONObject(body);
                        String tag = o.optString("tag_name", "");
                        ver = (tag.startsWith("v") || tag.startsWith("V"))
                                ? tag.substring(1) : tag;
                        url = o.optString("html_url", "");
                        notes = o.optString("body", "");
                        has = isNewer(ver, local);
                    }
                    conn.disconnect();
                } catch (Throwable ignored) {
                    // 网络失败/解析失败：静默忽略
                }
                final boolean fHas = has;
                final String fVer = ver;
                final String fUrl = url;
                final String fNotes = notes;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onResult(fHas, fVer, fUrl, fNotes);
                    }
                });
            }
        }, "update-check").start();
    }

    private static String localVersion(Activity a) {
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return pi.versionName == null ? "0" : pi.versionName;
        } catch (Throwable t) {
            return "0";
        }
    }

    /** 远端版本是否比本地新（按点分段数字比较，如 1.10 > 1.9） */
    static boolean isNewer(String remote, String local) {
        if (remote == null || remote.isEmpty()) return false;
        String[] ra = remote.split("\\.");
        String[] la = (local == null || local.isEmpty() ? "0" : local).split("\\.");
        int n = Math.max(ra.length, la.length);
        for (int i = 0; i < n; i++) {
            int r = i < ra.length ? parse(ra[i]) : 0;
            int l = i < la.length ? parse(la[i]) : 0;
            if (r > l) return true;
            if (r < l) return false;
        }
        return false; // 相同不算更新
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int k;
        while ((k = in.read(buf)) > 0) bos.write(buf, 0, k);
        in.close();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
