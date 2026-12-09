package com.zcode.shell;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** 设置页：远程地址管理 + 开关 + 创建桌面快捷方式 */
public class ConfigActivity extends Activity {

    private Store store;
    private List<Store.Entry> items = new ArrayList<>();
    private BaseAdapter adapter;
    private TextView configHint;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 诊断：任何启动期异常都不闪退，落盘 + 弹窗展示堆栈
        try {
            initUi();
        } catch (Throwable t) {
            CrashLogger.save(CrashLogger.buildTrace(Thread.currentThread(), t));
            try {
                new AlertDialog.Builder(this)
                        .setTitle("设置页启动出错（已记录到 Download/zcode-crash.txt）")
                        .setMessage(CrashLogger.buildTrace(Thread.currentThread(), t))
                        .setPositiveButton("退出", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                finish();
                            }
                        })
                        .setNegativeButton("重试", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                recreate();
                            }
                        })
                        .show();
            } catch (Throwable ignored) {
                finish();
            }
        }
    }

    /** 自写 Adapter：simple_list_item_2 根节点是 TwoLineListItem，
     *  ArrayAdapter 会强转 TextView 导致 ClassCastException，故手动绑定 */
    private class EntryAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = getLayoutInflater().inflate(
                        android.R.layout.simple_list_item_2, parent, false);
            }
            Store.Entry e = items.get(position);
            TextView t1 = v.findViewById(android.R.id.text1);
            TextView t2 = v.findViewById(android.R.id.text2);
            t1.setText(e.name);
            t1.setTextColor(0xFFFFFFFF);
            t2.setText(e.url);
            t2.setTextColor(0xFF8A8A8A);
            t2.setMaxLines(1);
            t2.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            return v;
        }
    }

    private void initUi() {
        setContentView(R.layout.activity_config);

        store = new Store(this);

        Switch swLock = findViewById(R.id.swLock);
        Switch swKeep = findViewById(R.id.swKeep);
        Switch swDesktop = findViewById(R.id.swDesktop);
        configHint = findViewById(R.id.configHint);

        swLock.setChecked(store.lockEnabled());
        swKeep.setChecked(store.keepAlive());
        swDesktop.setChecked(store.desktopUA());

        swLock.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                store.setLockEnabled(isChecked);
            }
        });
        swKeep.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                store.setKeepAlive(isChecked);
                Intent svc = new Intent(ConfigActivity.this, KeepAliveService.class);
                if (isChecked) startService(svc); else stopService(svc);
            }
        });
        swDesktop.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                store.setDesktopUA(isChecked);
            }
        });

        ListView list = findViewById(R.id.list);
        adapter = new EntryAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                showMenu(position);
            }
        });

        Button add = findViewById(R.id.btnAdd);
        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showEdit(-1);
            }
        });

        // 诊断入口：长按底部提示查看存储的原始 JSON
        configHint.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                new AlertDialog.Builder(ConfigActivity.this)
                        .setTitle("存储原始数据（诊断）")
                        .setMessage(store.rawDump())
                        .setPositiveButton("好", null)
                        .show();
                return true;
            }
        });

        refresh();
    }

    private void refresh() {
        items = store.list();
        adapter.notifyDataSetChanged();

        if (items.isEmpty()) {
            configHint.setText("还没有地址：点下方按钮添加。长按本行可查看存储原始数据。");
        } else {
            int ae = Math.min(Math.max(store.activeEntry(), 0), items.size() - 1);
            store.setActiveEntry(ae);
            configHint.setText("已保存 " + items.size() + " 条。长按本行可查看存储原始数据。");
        }
    }

    private void showMenu(final int pos) {
        if (pos < 0 || pos >= items.size()) return;
        final Store.Entry e = items.get(pos);
        String[] opts = new String[]{"打开", "编辑", "创建桌面快捷方式", "删除"};
        new AlertDialog.Builder(this)
                .setTitle(e.name)
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        switch (which) {
                            case 0:
                                store.setActiveEntry(pos);
                                setResult(RESULT_OK);
                                finish();
                                break;
                            case 1:
                                showEdit(pos);
                                break;
                            case 2:
                                pinShortcut(e);
                                break;
                            case 3:
                                items.remove(pos);
                                store.saveList(items);
                                if (store.activeEntry() >= items.size()) {
                                    store.setActiveEntry(Math.max(items.size() - 1, 0));
                                }
                                refresh();
                                break;
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** -1 = 新增，否则编辑第 pos 条。校验失败时弹窗不关闭，保留已输入内容 */
    private void showEdit(final int pos) {
        View form = getLayoutInflater().inflate(R.layout.dialog_url, null);
        final EditText editName = form.findViewById(R.id.editName);
        final EditText editUrl = form.findViewById(R.id.editUrl);
        if (pos >= 0 && pos < items.size()) {
            editName.setText(items.get(pos).name);
            editUrl.setText(items.get(pos).url);
        }

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(pos >= 0 ? "编辑地址" : "添加地址")
                .setView(form)
                .setPositiveButton("保存", null) // 先挂空监听，稍后接管，避免校验失败也关闭
                .setNegativeButton("取消", null)
                .create();

        dlg.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface dialog) {
                AlertDialog ad = (AlertDialog) dialog;
                Button save = ad.getButton(AlertDialog.BUTTON_POSITIVE);
                save.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String url = editUrl.getText().toString().trim();
                        String name = editName.getText().toString().trim();

                        if (url.isEmpty()) {
                            // 校验失败：不关闭弹窗，标红提示，保留输入
                            editUrl.setError("请填写远程地址");
                            editUrl.requestFocus();
                            Toast.makeText(ConfigActivity.this, "地址不能为空，弹窗已保留你的输入",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (!url.contains("://")) url = "https://" + url;
                        if (name.isEmpty()) {
                            try {
                                name = android.net.Uri.parse(url).getHost();
                            } catch (Exception ignored) {
                            }
                            if (name == null || name.isEmpty()) name = url;
                        }

                        boolean ok;
                        try {
                            if (pos >= 0 && pos < items.size()) {
                                items.get(pos).name = name;
                                items.get(pos).url = url;
                            } else {
                                items.add(new Store.Entry(name, url));
                            }
                            ok = store.saveList(items);
                        } catch (Exception ex) {
                            Toast.makeText(ConfigActivity.this, "保存出错：" + ex.getMessage(),
                                    Toast.LENGTH_LONG).show();
                            return;
                        }

                        if (ok) {
                            refresh();
                            Toast.makeText(ConfigActivity.this, "已保存：" + name,
                                    Toast.LENGTH_SHORT).show();
                            ad.dismiss();
                        } else {
                            // commit 失败：保留弹窗与输入
                            Toast.makeText(ConfigActivity.this, "写入存储失败，请重试",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        });

        dlg.show();
    }

    private void pinShortcut(Store.Entry e) {
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            Toast.makeText(this, "系统不支持创建桌面快捷方式", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra("open_url", e.url);
        ShortcutInfo info = new ShortcutInfo.Builder(this, "url_" + e.url.hashCode())
                .setShortLabel(e.name)
                .setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                .setIntent(intent)
                .build();
        sm.requestPinShortcut(info, null);
        Toast.makeText(this, "请在弹出的提示中确认添加", Toast.LENGTH_SHORT).show();
    }
}
