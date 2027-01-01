package com.tailv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 「添加 App」：列出手机里所有能启动的应用，点一下加进拦截列表，再点一下取消。
 * 不靠猜包名，也不自动扫描，全部手动挑选。
 */
public class AppPickerActivity extends Activity {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static class Item {
        String pkg;
        String label;
        Drawable icon;
    }

    private final List<Item> all = new ArrayList<>();
    private final List<Item> shown = new ArrayList<>();
    private AppAdapter adapter;
    private TextView countPill;
    private TextView emptyView;
    private String query = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.load(this);
        setTheme(Theme.dark ? R.style.AppTheme : R.style.AppThemeLight);
        super.onCreate(savedInstanceState);
        Theme.applyWindow(this);
        loadApps();
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshFilter(query);
    }

    private void loadApps() {
        all.clear();
        Set<String> seen = new HashSet<>();
        try {
            PackageManager pm = getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
                Item it = new Item();
                it.pkg = pkg;
                CharSequence lab = ri.loadLabel(pm);
                it.label = lab == null ? pkg : lab.toString();
                try {
                    it.icon = ri.loadIcon(pm);
                } catch (Exception e) {
                    it.icon = null;
                }
                all.add(it);
            }
        } catch (Exception ignored) {
        }
        // 被限制的应用处于「禁用」状态，queryIntentActivities 查不到；手动补进列表，
        // 否则重新进来搜索会提示「没有找到这个应用」，也看不到自己限制过哪些
        try {
            PackageManager pm = getPackageManager();
            for (String pkg : AppConfig.blocked(this)) {
                if (pkg == null || seen.contains(pkg) || pkg.equals(getPackageName())) continue;
                try {
                    android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    Item it = new Item();
                    it.pkg = pkg;
                    CharSequence lab = pm.getApplicationLabel(ai);
                    it.label = lab == null ? pkg : lab.toString();
                    try {
                        it.icon = pm.getApplicationIcon(ai);
                    } catch (Exception e) {
                        it.icon = null;
                    }
                    all.add(it);
                    seen.add(pkg);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        Collections.sort(all, (a, b) -> a.label.compareToIgnoreCase(b.label));
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.bg);

        // 顶栏
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 6));

        FrameLayout back = new FrameLayout(this);
        back.setBackground(Ui.rippleCircle(Theme.card, Theme.alpha(Theme.accent, 0.18f), this));
        ImageView backIcon = new ImageView(this);
        backIcon.setImageResource(R.drawable.ic_back);
        backIcon.setColorFilter(Theme.text);
        back.addView(backIcon, new FrameLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20), Gravity.CENTER));
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));

        TextView title = Ui.tv(this, "选择应用", 20, Theme.text, Ui.HEAVY);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1);
        tlp.setMargins(Ui.dp(this, 12), 0, 0, 0);
        top.addView(title, tlp);

        countPill = Ui.pillText(this, "已限制 0 个", Theme.accent, Theme.accentSoft);
        top.addView(countPill);
        root.addView(top);

        // 搜索框
        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setOrientation(LinearLayout.HORIZONTAL);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 100, this));
        searchWrap.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        ImageView si = new ImageView(this);
        si.setImageResource(R.drawable.ic_search);
        si.setColorFilter(Theme.text3);
        searchWrap.addView(si, new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)));
        EditText search = new EditText(this);
        search.setBackground(null);
        search.setHint("搜索应用名称");
        search.setHintTextColor(Theme.text3);
        search.setTextColor(Theme.text);
        search.setTextSize(15);
        search.setSingleLine(true);
        search.setIncludeFontPadding(false);
        search.setPadding(Ui.dp(this, 10), Ui.dp(this, 13), 0, Ui.dp(this, 13));
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                refreshFilter(query);
            }
        });
        searchWrap.addView(search, new LinearLayout.LayoutParams(0, WRAP, 1));
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        swlp.setMargins(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 6));
        root.addView(searchWrap, swlp);

        // 列表
        FrameLayout listWrap = new FrameLayout(this);
        ListView list = new ListView(this);
        list.setBackgroundColor(Theme.bg);
        list.setDivider(new ColorDrawable(Theme.cardStroke));
        list.setDividerHeight(Math.max(1, Ui.dp(this, 1)));
        list.setPadding(Ui.dp(this, 18), Ui.dp(this, 4), Ui.dp(this, 18), Ui.dp(this, 16));
        list.setClipToPadding(false);
        list.setVerticalScrollBarEnabled(false);
        list.setSelector(new ColorDrawable(0x00000000));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new AppAdapter();
        list.setAdapter(adapter);
        listWrap.addView(list, new FrameLayout.LayoutParams(MATCH, MATCH));

        emptyView = Ui.tv(this, "没有找到这个应用", 14, Theme.text3, Ui.REGULAR);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        listWrap.addView(emptyView, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));

        root.addView(listWrap, new LinearLayout.LayoutParams(MATCH, 0, 1));

        setContentView(root);
        refreshFilter("");
        // 进入时不要自动弹出键盘（会遮住半个列表）；点搜索框再搜
        search.clearFocus();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
    }

    private void refreshFilter(String q) {
        shown.clear();
        String qq = q == null ? "" : q.toLowerCase(Locale.ROOT);
        for (Item it : all) {
            if (!qq.isEmpty()) {
                boolean hit = it.label.toLowerCase(Locale.ROOT).contains(qq) || it.pkg.toLowerCase(Locale.ROOT).contains(qq);
                if (!hit) continue;
            }
            shown.add(it);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
        if (emptyView != null) emptyView.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        updateCount();
    }

    private void updateCount() {
        if (countPill == null) return;
        countPill.setText("已限制 " + AppConfig.blocked(this).size() + " 个");
    }

    /** 把 App 放出拦截名单需要手打短语，避免顺手就解掉。 */
    private void confirmUnlock(final Item it, final Runnable after) {
        if (ShizukuLock.active(this) && !ShizukuLock.usable()) {
            Toast.makeText(this, "先启动 Shizuku，否则解除后应用还是停用状态", Toast.LENGTH_LONG).show();
            Activate.openShizuku(this);
            return;
        }
        final String phrase = "我要解除限制";
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 6), Ui.dp(this, 20), 0);
        TextView desc = Ui.tv(this, "解除后，打开「" + it.label + "」不再受限，也不再计时。\n确定要解除，请输入：" + phrase,
                13.5f, Theme.text2, Ui.REGULAR);
        desc.setLineSpacing(Ui.dp(this, 4), 1f);
        box.addView(desc);

        final EditText input = new EditText(this);
        input.setBackground(Ui.roundStroke(Theme.card2, Theme.cardStroke, 12, this));
        input.setTextColor(Theme.text);
        input.setHintTextColor(Theme.text3);
        input.setHint("在这里输入上面那句话");
        input.setTextSize(15);
        input.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11));
        input.setIncludeFontPadding(false);
        input.setSingleLine(true);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(MATCH, WRAP);
        ilp.topMargin = Ui.dp(this, 12);
        box.addView(input, ilp);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("解除限制")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("解除", (d, w) -> {
                    AppConfig.unlockApp(this, it.pkg);
                    Toast.makeText(this, "已解除限制：" + it.label, Toast.LENGTH_SHORT).show();
                    after.run();
                })
                .create();
        dlg.setOnShowListener(d -> {
            final Button ok = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
            ok.setEnabled(false);
            input.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after2) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    String typed = s == null ? "" : s.toString().replaceAll("\\s+", "");
                    ok.setEnabled(typed.equals(phrase));
                }
            });
        });
        dlg.show();
    }

    private class AppAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Item getItem(int position) {
            return shown.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final Item it = getItem(position);
            Holder h;
            LinearLayout row;
            if (convertView instanceof LinearLayout && convertView.getTag() instanceof Holder) {
                row = (LinearLayout) convertView;
                h = (Holder) convertView.getTag();
            } else {
                row = new LinearLayout(AppPickerActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, Ui.dp(AppPickerActivity.this, 11), 0, Ui.dp(AppPickerActivity.this, 11));
                h = new Holder();
                h.icon = new ImageView(AppPickerActivity.this);
                row.addView(h.icon, new LinearLayout.LayoutParams(Ui.dp(AppPickerActivity.this, 40), Ui.dp(AppPickerActivity.this, 40)));
                h.label = Ui.tv(AppPickerActivity.this, "", 15, Theme.text, Ui.MEDIUM);
                h.pkg = Ui.tv(AppPickerActivity.this, "", 11, Theme.text3, Ui.REGULAR);
                h.pkg.setMaxLines(1);
                LinearLayout col = new LinearLayout(AppPickerActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(h.label);
                col.addView(h.pkg, Ui.lpMargins(MATCH, WRAP, 0, Ui.dp(AppPickerActivity.this, 3), 0, 0));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1);
                clp.setMargins(Ui.dp(AppPickerActivity.this, 12), 0, Ui.dp(AppPickerActivity.this, 8), 0);
                row.addView(col, clp);
                h.action = new FrameLayout(AppPickerActivity.this);
                row.addView(h.action, new LinearLayout.LayoutParams(Ui.dp(AppPickerActivity.this, 40), Ui.dp(AppPickerActivity.this, 40)));
                row.setTag(h);
                h.row = row;
            }

            if (it.icon != null) h.icon.setImageDrawable(it.icon);
            else h.icon.setImageResource(R.drawable.ic_stat_shield);
            h.label.setText(it.label);
            h.pkg.setText(it.pkg);

            final boolean locked = AppConfig.blocked(AppPickerActivity.this).contains(it.pkg);
            h.action.removeAllViews();
            if (locked) {
                FrameLayout badge = new FrameLayout(AppPickerActivity.this);
                badge.setBackground(Ui.circle(Theme.accent, AppPickerActivity.this));
                ImageView ck = new ImageView(AppPickerActivity.this);
                ck.setImageResource(R.drawable.ic_check);
                ck.setColorFilter(Theme.onAccent);
                badge.addView(ck, new FrameLayout.LayoutParams(Ui.dp(AppPickerActivity.this, 16), Ui.dp(AppPickerActivity.this, 16), Gravity.CENTER));
                h.action.addView(badge, new FrameLayout.LayoutParams(Ui.dp(AppPickerActivity.this, 28), Ui.dp(AppPickerActivity.this, 28), Gravity.CENTER));
            } else {
                FrameLayout badge = new FrameLayout(AppPickerActivity.this);
                badge.setBackground(Ui.circleStroke(Theme.card2, Theme.cardStroke, AppPickerActivity.this));
                ImageView plus = new ImageView(AppPickerActivity.this);
                plus.setImageResource(R.drawable.ic_plus);
                plus.setColorFilter(Theme.accent);
                badge.addView(plus, new FrameLayout.LayoutParams(Ui.dp(AppPickerActivity.this, 16), Ui.dp(AppPickerActivity.this, 16), Gravity.CENTER));
                h.action.addView(badge, new FrameLayout.LayoutParams(Ui.dp(AppPickerActivity.this, 28), Ui.dp(AppPickerActivity.this, 28), Gravity.CENTER));
            }

            final Holder fh = h;
            row.setOnClickListener(v -> {
                boolean isLocked = AppConfig.blocked(AppPickerActivity.this).contains(it.pkg);
                if (isLocked) {
                    if (AppConfig.isStrictLocked(AppPickerActivity.this)) {
                        Toast.makeText(AppPickerActivity.this, "锁定期内不可更改", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    confirmUnlock(it, () -> {
                        updateCount();
                        notifyDataSetChanged();
                    });
                } else {
                    AppConfig.lockApp(AppPickerActivity.this, it.pkg);
                    Toast.makeText(AppPickerActivity.this, "已限制：" + it.label, Toast.LENGTH_SHORT).show();
                    updateCount();
                    notifyDataSetChanged();
                }
            });
            return row;
        }

        private class Holder {
            LinearLayout row;
            ImageView icon;
            TextView label;
            TextView pkg;
            FrameLayout action;
        }
    }
}