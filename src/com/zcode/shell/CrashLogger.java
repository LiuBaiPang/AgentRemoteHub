package com.zcode.shell;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 全局崩溃捕获：把堆栈写到公共 Download/zcode-crash.txt，
 * 便于在不连接调试器的情况下定位闪退原因。
 */
public final class CrashLogger {

    private static final String FILE_NAME = "zcode-crash.txt";
    private static Context appCtx;

    private CrashLogger() {
    }

    /** 在 Activity 最早期调用 */
    public static void install(Context ctx) {
        if (appCtx == null) appCtx = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    save(buildTrace(t, e));
                } catch (Throwable ignored) {
                }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    public static String buildTrace(Thread t, Throwable e) {
        StringWriter sw = new StringWriter();
        e.printStackTrace(new PrintWriter(sw));
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        return "===== " + ts + "  thread=" + (t == null ? "?" : t.getName()) + " =====\n" + sw;
    }

    /** 写入公共 Download 目录（固定文件名，覆盖旧日志） */
    public static void save(String trace) {
        if (appCtx == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                // MediaStore：API 29+ 无需存储权限
                ContentResolver cr = appCtx.getContentResolver();
                cr.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{FILE_NAME});
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, FILE_NAME);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri != null) {
                    OutputStream os = cr.openOutputStream(uri);
                    if (os != null) {
                        try {
                            os.write(trace.getBytes("UTF-8"));
                        } finally {
                            try {
                                os.close();
                            } catch (Exception ignored) {
                            }
                        }
                    }
                    v.clear();
                    v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    cr.update(uri, v, null, null);
                }
            } else {
                // API 28：有 WRITE 权限，直接写公共目录
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                File f = new File(dir, FILE_NAME);
                FileOutputStream fos = new FileOutputStream(f, false);
                try {
                    fos.write(trace.getBytes("UTF-8"));
                } finally {
                    try {
                        fos.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
            // 诊断工具自身绝不能把宿主带崩
        }
    }
}
