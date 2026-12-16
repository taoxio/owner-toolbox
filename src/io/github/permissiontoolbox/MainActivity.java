package io.github.permissiontoolbox;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 权限工具箱 —— 本工具自己就是设备的 Device Owner，直接调用 DPM 把应用设为「不可卸载」。
 * 界面：底部三个标签页（设备 / 应用 / 设置），设置页里点条目进子页。
 */
public class MainActivity extends Activity {

    private static final String TAG = "UL";
    // 构建标记：用于溯源，请勿移除
    static final String BUILD_TAG = "PT-2.4.0-20261216-taoxi";
    private static final String SCOPE_PKG_ACCESS = "delegation-package-access";
    private static final String SCOPE_BLOCK_UNINSTALL = "delegation-block-uninstall";
    private static final String SCOPE_PERMISSION_GRANT = "delegation-permission-grant";
    // ===== 发布信息：发布前改成你自己的（留空则不显示对应行）=====
    private static final String DEV_NAME = "Taoxi";
    private static final String SITE_URL = "";        // 例：https://example.com
    private static final String SITE_TEXT = "";       // 例：example.com
    private static final String GITHUB_REPO = "taoxio/owner-toolbox";
    // ==========================================================

    private static final String PREF = "perm_toolbox";
    private static final String KEY_NOTICE = "notice_shown";

    private static final int TAB_PERM = 0;
    private static final int TAB_APP = 1;
    private static final int TAB_SETTINGS = 2;
    /** 静默安装：选择 APK 的请求码 */
    private static final int REQ_PICK_APK = 1001;
    /** 列表行左侧的 emoji 图标：关闭后保留占位宽度，标题不位移 */
    private static final boolean SHOW_ITEM_ICONS = false;

    private final Set<String> selected = new HashSet<>();
    private final List<String[]> apps = new ArrayList<>();
    private final Map<String, Integer> dangerCounts = new HashMap<>();
    private final Map<String, TextView> rows = new HashMap<>();

    private LinearLayout listBox;
    private TextView status;
    private TextView logView;
    private EditText search;
    private ScrollView appScroll;
    /** 应用列表右侧的快速拖动条 */
    private View fastThumb;
    private boolean fastDragging = false;
    private float fastDragStartY;
    private float fastDragStartTrans;
    private DevicePolicyManager dpm;
    private String filter = "";
    /** 是否在列表里显示系统应用（默认不显示） */
    private boolean showSystem = false;

    private View[] pages;
    private View mainRoot;
    private View lockRoot;
    private long pausedAt = 0;
    private TextView pwLabel;
    private TextView[] tabTexts;
    private TextView[] tabIcons;
    private View tabBar;
    private int tab = TAB_PERM;
    /** 子页容器：盖在标签内容之上，点进去后可以返回 */
    private FrameLayout subHost;

    @Override
    protected void onPause() {
        super.onPause();
        pausedAt = System.currentTimeMillis();
    }

    /** 每次回到界面查一次"我还是不是设备所有者"，防止界面显示已锁而实际早就没了（假安全） */
    private boolean ownerChecked = false;

    @Override
    protected void onResume() {
        super.onResume();
        checkOwnerAlive();
    }

    private void checkOwnerAlive() {
        if (ownerChecked) return;
        ownerChecked = true;
        try {
            if (dpm == null) return;
            if (dpm.isDeviceOwnerApp(getPackageName())) return;
            new AlertDialog.Builder(this)
                    .setTitle("设备所有者已丢失")
                    .setMessage("本工具当前不是设备所有者，之前锁定的应用已经可以被卸载。\n\n"
                            + "如果这不是你主动操作的，说明系统策略被改动过，请检查后再重新接管。")
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Log.d(TAG, "build=" + BUILD_TAG);
        dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F7F7F7"));

        FrameLayout content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        pages = new View[]{
                buildDevicePage(),
                buildAppPage(),
                buildSettingsPage()
        };
        for (View p : pages) content.addView(p);

        subHost = new FrameLayout(this);
        subHost.setVisibility(View.GONE);
        subHost.setBackgroundColor(Color.parseColor("#F7F8FA"));
        content.addView(subHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tabBar = buildTabBar();
        root.addView(tabBar);
        mainRoot = root;

        FrameLayout shell = new FrameLayout(this);
        shell.addView(root);
        lockRoot = buildLockView();
        lockRoot.setVisibility(View.GONE);
        shell.addView(lockRoot);
        setContentView(shell);

        switchTab(TAB_PERM);
        loadApps();
        refreshDeviceState();
        Log.i(TAG, "Shizuku 状态：" + shizukuState());

        if (!getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(KEY_NOTICE, false)) {
            showNotice();
        }
        if (!hasPassword() && readMarker() != null) {
            showRecoverRequired();
        } else {
            showMain();
        }
    }

    /** 数据被清过：要求输入恢复码后才能继续 */
    private void showRecoverRequired() {
        final EditText code = new EditText(this);
        code.setHint("输入 8 位恢复码");
        code.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("检测到本机曾设置过保护")
                .setMessage("应用数据被清除过，但保护记录仍在。\n请输入当初的恢复码；"
                        + "没有恢复码将无法解除已锁定的应用。")
                .setView(code)
                .setCancelable(false)
                .setPositiveButton("验证", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        if (checkRecoveryByMarker(code.getText().toString())) {
                            toast("验证通过，请设置新密码");
                            dlgSet();
                            showMain();
                        } else {
                            toast("恢复码不正确");
                            showRecoverRequired();
                        }
                    }
                })
                .show();
    }

    // ---------------- 密码保护 ----------------

    private boolean hasPassword() {
        return getSharedPreferences(PREF, MODE_PRIVATE).getString("pw_hash", "").length() > 0;
    }

    private String hashPw(String pw) {
        try {
            String salt = getSharedPreferences(PREF, MODE_PRIVATE).getString("pw_salt", "");
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((salt + ":" + pw).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private String hashWith(String salt, String pw) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((salt + ":" + pw).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private String newCode() {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        java.util.Random r = new java.util.Random();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    /** 设置密码，同时生成一次性恢复码；返回恢复码 */
    private String setPassword(String pw) {
        String code = newCode();
        String rcSalt = String.valueOf(System.currentTimeMillis());
        getSharedPreferences(PREF, MODE_PRIVATE).edit()
                .putString("rc_salt", rcSalt)
                .putString("rc_hash", hashWith(rcSalt, code)).apply();
        setPasswordRaw(pw);
        writeMarker();
        return code;
    }

    // ===== 外部标记：App 数据被清也能知道"曾经设过保护" =====
    private static final java.io.File MARKER =
            new java.io.File("/sdcard/.pt_marker");

    private boolean hasAllFiles() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                return android.os.Environment.isExternalStorageManager();
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void requestAllFiles() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.content.Intent i = new android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        } catch (Throwable t) {
            toast("请到系统设置里授予「所有文件访问」权限");
        }
    }

    private void writeMarker() {
        if (!hasAllFiles()) return;
        String salt = getSharedPreferences(PREF, MODE_PRIVATE).getString("rc_salt", "");
        String hash = getSharedPreferences(PREF, MODE_PRIVATE).getString("rc_hash", "");
        try {
            java.io.FileOutputStream f = new java.io.FileOutputStream(MARKER);
            f.write(("v1\n" + salt + "\n" + hash + "\n").getBytes("UTF-8"));
            f.close();
        } catch (Throwable t) {
            Log.e(TAG, "写标记失败", t);
        }
    }

    /** 读取标记；返回 [salt, hash]，没有则 null */
    private String[] readMarker() {
        try {
            if (!MARKER.exists()) return null;
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(MARKER), "UTF-8"));
            String v = r.readLine(), salt = r.readLine(), hash = r.readLine();
            r.close();
            if (v == null || salt == null || hash == null) return null;
            return new String[]{salt, hash};
        } catch (Throwable t) {
            return null;
        }
    }

    private void deleteMarker() {
        try { MARKER.delete(); } catch (Throwable ignored) {}
    }

    private boolean checkRecoveryByMarker(String code) {
        String[] m = readMarker();
        if (m == null) return false;
        return m[1].equals(hashWith(m[0], code.trim().toUpperCase()));
    }

    private boolean checkRecovery(String code) {
        String h = getSharedPreferences(PREF, MODE_PRIVATE).getString("rc_hash", "");
        String salt = getSharedPreferences(PREF, MODE_PRIVATE).getString("rc_salt", "");
        return h.length() > 0 && h.equals(hashWith(salt, code.trim().toUpperCase()));
    }

    private void setPasswordRaw(String pw) {
        String salt = String.valueOf(System.currentTimeMillis());
        getSharedPreferences(PREF, MODE_PRIVATE).edit()
                .putString("pw_salt", salt).putString("pw_hash", "").apply();
        String h = hashPw(pw);
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putString("pw_hash", h).apply();
    }

    private void clearPassword() {
        deleteMarker();
        getSharedPreferences(PREF, MODE_PRIVATE).edit()
                .remove("pw_hash").remove("pw_salt").apply();
    }

    private boolean checkPw(String pw) {
        String h = getSharedPreferences(PREF, MODE_PRIVATE).getString("pw_hash", "");
        return h.length() > 0 && h.equals(hashPw(pw));
    }

    private View buildLockView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        int pad = (int) (28 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        TextView t = new TextView(this);
        t.setText("🔒 已锁定");
        t.setTextSize(22);
        t.setGravity(Gravity.CENTER);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("输入密码后可进入权限工具箱");
        sub.setTextSize(12);
        sub.setTextColor(Color.GRAY);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, 8, 0, 24);
        box.addView(sub);

        final EditText pw = new EditText(this);
        pw.setHint("密码");
        pw.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pw.setSingleLine(true);
        pw.setGravity(Gravity.CENTER);
        box.addView(pw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button ok = new Button(this);
        ok.setAllCaps(false);
        ok.setText("解锁");
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (checkPw(pw.getText().toString())) {
                    pw.setText("");
                    showMain();
                } else {
                    pw.setText("");
                    Toast.makeText(MainActivity.this, "密码错误", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.topMargin = (int) (12 * getResources().getDisplayMetrics().density);
        box.addView(ok, olp);

        return box;
    }

    private void showMain() {
        lockRoot.setVisibility(View.GONE);
        mainRoot.setVisibility(View.VISIBLE);
    }

    private void refreshLockState() {
        if (hasPassword()) {
            lockRoot.setVisibility(View.VISIBLE);
            mainRoot.setVisibility(View.GONE);
        } else {
            showMain();
        }
    }

    /** 敏感操作（解除保护）前要求密码；未设密码则直接执行 */
    private void requirePassword(final Runnable action) {
        if (!hasPassword()) { action.run(); return; }
        final EditText pw = mkPwInput("输入密码");
        new AlertDialog.Builder(this)
                .setTitle("需要密码")
                .setView(pw)
                .setPositiveButton("确定", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        if (checkPw(pw.getText().toString())) action.run();
                        else toast("密码错误");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private EditText mkPwInput(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setSingleLine(true);
        return e;
    }

    private void passwordDialog() {
        if (!hasPassword()) { dlgSet(); return; }
        new AlertDialog.Builder(this)
                .setTitle("密码保护")
                .setItems(new String[]{"修改密码", "关闭密码", "忘记密码（用恢复码重置）"},
                        new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int which) {
                                if (which == 0) dlgChange();
                                else if (which == 1) dlgDisable();
                                else dlgRecover();
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    private void dlgSet() {
        if (!hasAllFiles()) {
            new AlertDialog.Builder(this)
                    .setTitle("需要「所有文件访问」权限")
                    .setMessage("为了在清除数据后仍能识别本机设过保护，需要在 App 之外保存一个标记文件。\n"
                            + "请在接下来的系统设置里，允许本应用访问所有文件。")
                    .setPositiveButton("去授权", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int w) {
                            requestAllFiles();
                        }
                    })
                    .setNegativeButton("暂不", null)
                    .show();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        final EditText p1 = mkPwInput("输入新密码");
        final EditText p2 = mkPwInput("再输入一次（确认）");
        box.addView(p1);
        box.addView(p2);
        new AlertDialog.Builder(this)
                .setTitle("设置密码")
                .setMessage("设置后：解除他人应用锁定、释放设备所有者时需要输入此密码。")
                .setView(box)
                .setPositiveButton("设置", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String a1 = p1.getText().toString().trim();
                        String a2 = p2.getText().toString().trim();
                        if (a1.isEmpty()) { toast("密码不能为空"); return; }
                        if (!a1.equals(a2)) { toast("两次输入不一致"); return; }
                        String code = setPassword(a1);
                        refreshPwLabel();
                        showRecoveryCode(code);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void dlgChange() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        final EditText oldPw = mkPwInput("当前密码");
        final EditText p1 = mkPwInput("新密码");
        final EditText p2 = mkPwInput("再输入一次新密码（确认）");
        box.addView(oldPw);
        box.addView(p1);
        box.addView(p2);
        new AlertDialog.Builder(this)
                .setTitle("修改密码")
                .setView(box)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        if (!checkPw(oldPw.getText().toString())) { toast("当前密码不正确"); return; }
                        String a1 = p1.getText().toString().trim();
                        String a2 = p2.getText().toString().trim();
                        if (a1.isEmpty()) { toast("新密码不能为空"); return; }
                        if (!a1.equals(a2)) { toast("两次输入不一致"); return; }
                        String code = setPassword(a1);
                        refreshPwLabel();
                        showRecoveryCode(code);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void dlgDisable() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        final EditText oldPw = mkPwInput("输入当前密码");
        box.addView(oldPw);
        new AlertDialog.Builder(this)
                .setTitle("关闭密码保护")
                .setMessage("关闭后，任何人都能在本工具里解除锁定。")
                .setView(box)
                .setPositiveButton("关闭密码", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        if (!checkPw(oldPw.getText().toString())) { toast("密码不正确"); return; }
                        clearPassword();
                        toast("已关闭密码保护");
                        refreshPwLabel();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showRecoveryCode(String code) {
        new AlertDialog.Builder(this)
                .setTitle("请记下恢复码")
                .setMessage("忘记密码时，用这串恢复码可以重置：\n\n" + code
                        + "\n\n请抄在纸上或截图保存。它只显示这一次。\n"
                        + "如果恢复码也丢了，只能在系统设置里清除本应用数据来重置（已锁定的应用不受影响）。")
                .setPositiveButton("我已记下", null)
                .show();
    }

    private void dlgRecover() {
        final EditText code = new EditText(this);
        code.setHint("输入恢复码");
        code.setSingleLine(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        box.addView(code);

        new AlertDialog.Builder(this)
                .setTitle("用恢复码重置密码")
                .setMessage("输入设置密码时给你的 8 位恢复码。")
                .setView(box)
                .setPositiveButton("下一步", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        if (!checkRecovery(code.getText().toString())) { toast("恢复码不正确"); return; }
                        dlgSet();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void refreshPwLabel() {
        if (pwLabel != null) {
            pwLabel.setText(hasPassword() ? "已开启" : "未开启");
            pwLabel.setTextColor(hasPassword()
                    ? Color.parseColor("#2E7D32") : Color.parseColor("#999999"));
        }
    }

    // ---------------- 设备页（身份） ----------------

    private View buildDevicePage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F2F3F5"));
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * d);
        box.setPadding(pad, pad + statusBarHeight(), pad, pad);
        sv.addView(box);

        TextView h = new TextView(this);
        h.setText("设备");
        h.setTextSize(22);
        box.addView(h);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(Color.WHITE, 14, 0));
        int cp = (int) (16 * d);
        card.setPadding(cp, cp, cp, cp);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = (int) (16 * d);
        box.addView(card, clp);

        status = new TextView(this);
        status.setTextSize(16);
        card.addView(status);

        TextView detail = new TextView(this);
        detail.setTextSize(12);
        detail.setTextColor(Color.parseColor("#888888"));
        detail.setLineSpacing(0, 1.3f);
        detail.setPadding(0, (int) (10 * d), 0, 0);
        detail.setText("包名：" + getPackageName() + "\n"
                + "管理组件：" + SelfAdmin.class.getName());
        card.addView(detail);

        box.addView(bigButton("设备所有者管理", new View.OnClickListener() {
            @Override public void onClick(View v) {
                pushPage("设备所有者", buildOwnerPage());
            }
        }));

        box.addView(bigButton("工具调试", new View.OnClickListener() {
            @Override public void onClick(View v) { pushPage("工具调试", buildPolicyPage()); }
        }));

        if (!isDeviceOwner()) {
            box.addView(bigButton("Dhizuku 授权（委托模式）", new View.OnClickListener() {
                @Override public void onClick(View v) { pushPage("Dhizuku 授权", buildDhizukuPage()); }
            }));
        }

        TextView guide = new TextView(this);
        guide.setTextSize(12);
        guide.setTextColor(Color.parseColor("#999999"));
        guide.setLineSpacing(0, 1.3f);
        guide.setVisibility(View.GONE);
        box.addView(guide);

        refreshDeviceState();
        return sv;
    }

    // ---------------- 应用页 ----------------

    private View buildAppPage() {
        final FrameLayout page = new FrameLayout(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F2F3F5"));
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad + statusBarHeight(), pad, 0);

        float d0 = getResources().getDisplayMetrics().density;
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(roundBg(Color.parseColor("#EDEDED"), 22, 0));
        searchBox.setPadding((int) (14 * d0), 0, (int) (14 * d0), 0);

        TextView searchIcon = new TextView(this);
        searchIcon.setText("\uD83D\uDD0D");
        searchIcon.setTextSize(15);
        searchIcon.setPadding(0, 0, (int) (8 * d0), 0);
        searchBox.addView(searchIcon);

        search = new EditText(this);
        search.setHint("搜索应用");
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setBackground(null);
        search.setPadding(0, 0, 0, 0);
        searchBox.addView(search, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (44 * d0));
        slp.bottomMargin = pad;
        box.addView(searchBox, slp);

        // 「显示系统应用」开关 + 右侧「安全排查」
        final TextView sysToggle = new TextView(this);
        sysToggle.setTextSize(12);
        sysToggle.setPadding(6, 0, 6, (int) (8 * d0));
        showSystem = getSharedPreferences(PREF, MODE_PRIVATE).getBoolean("show_system", false);
        styleSysToggle(sysToggle);
        sysToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showSystem = !showSystem;
                getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean("show_system", showSystem).apply();
                styleSysToggle(sysToggle);
                loadApps();
            }
        });
        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        toggleRow.addView(sysToggle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView inspectPill = new TextView(this);
        inspectPill.setText("安全排查");
        inspectPill.setTextSize(12);
        inspectPill.setTextColor(Color.parseColor("#2E7D32"));
        inspectPill.setGravity(Gravity.CENTER);
        inspectPill.setPadding((int) (14 * d0), (int) (6 * d0), (int) (14 * d0), (int) (6 * d0));
        inspectPill.setBackground(roundBg(Color.parseColor("#E8F5E9"), 16, 0));
        inspectPill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pushPage("安全排查", buildInspectPage()); }
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = (int) (8 * d0);
        toggleRow.addView(inspectPill, ilp);
        box.addView(toggleRow);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                filter = s.toString().trim().toLowerCase();
                buildList();
            }
        });

        ScrollView sv = new ScrollView(this);
        appScroll = sv;
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        box.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        logView = new TextView(this);
        logView.setTextSize(11);
        logView.setTextColor(Color.rgb(0x88, 0x88, 0x88));
        logView.setPadding(4, 6, 4, 10);
        box.addView(logView);

        page.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 右侧快速拖动条（贴屏幕右边，盖在列表上方）
        fastThumb = new View(this);
        fastThumb.setBackground(new android.graphics.drawable.InsetDrawable(
                roundBg(Color.parseColor("#8A8A8A"), 3, 0),
                (int) (5 * d0), 0, (int) (4 * d0), 0));
        fastThumb.setAlpha(0.55f);
        fastThumb.setVisibility(View.GONE);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                (int) (14 * d0), (int) (48 * d0));
        tlp.gravity = Gravity.TOP | Gravity.RIGHT;
        tlp.rightMargin = (int) (2 * d0);
        page.addView(fastThumb, tlp);
        fastThumb.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, android.view.MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        fastDragging = true;
                        fastDragStartY = ev.getRawY();
                        fastDragStartTrans = v.getTranslationY();
                        v.animate().cancel();
                        v.setAlpha(1f);
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        if (!fastDragging || appScroll == null) return true;
                        float range = fastThumbRange();
                        float base = appScroll.getTop();
                        float ty = fastDragStartTrans + (ev.getRawY() - fastDragStartY);
                        if (ty < base) ty = base;
                        if (ty > base + range) ty = base + range;
                        v.setTranslationY(ty);
                        int max = scrollMax();
                        if (max > 0 && range > 0) {
                            float ratio = (ty - base) / range;
                            appScroll.scrollTo(0, Math.round(ratio * max));
                        }
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        fastDragging = false;
                        v.animate().alpha(0.55f).setDuration(500).start();
                        return true;
                }
                return false;
            }
        });
        // 列表滚动时同步拇指位置
        sv.getViewTreeObserver().addOnScrollChangedListener(new android.view.ViewTreeObserver.OnScrollChangedListener() {
            @Override public void onScrollChanged() { syncThumb(); }
        });
        sv.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                    int ol, int ot, int or, int ob) {
                syncThumb();
            }
        });

        return page;
    }

    private int scrollMax() {
        if (appScroll == null || appScroll.getChildCount() == 0) return 0;
        int max = appScroll.getChildAt(0).getHeight() - appScroll.getHeight();
        return max > 0 ? max : 0;
    }

    private float fastThumbRange() {
        if (fastThumb == null || appScroll == null) return 0f;
        float r = appScroll.getHeight() - fastThumb.getHeight();
        return r > 0 ? r : 0f;
    }

    private void syncThumb() {
        if (fastThumb == null || appScroll == null) return;
        int viewH = appScroll.getHeight();
        int contentH = appScroll.getChildCount() > 0 ? appScroll.getChildAt(0).getHeight() : 0;
        int max = contentH - viewH;
        if (viewH <= 0 || max <= 0) {
            if (fastThumb.getVisibility() != View.GONE) fastThumb.setVisibility(View.GONE);
            fastDragging = false;
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        int th = (int) (viewH * (viewH / (float) contentH));
        int minTh = (int) (48 * d);
        if (th < minTh) th = minTh;
        if (th > viewH / 3) th = viewH / 3;
        ViewGroup.LayoutParams lp = fastThumb.getLayoutParams();
        if (lp.height != th) {
            lp.height = th;
            fastThumb.setLayoutParams(lp);
        }
        if (fastThumb.getVisibility() != View.VISIBLE) fastThumb.setVisibility(View.VISIBLE);
        if (fastDragging) return;
        float ratio = appScroll.getScrollY() / (float) max;
        fastThumb.setTranslationY(appScroll.getTop() + ratio * (viewH - th));
    }

    private void styleSysToggle(TextView t) {
        t.setText(showSystem ? "✓ 已显示系统应用（点击隐藏）" : "显示系统应用（当前隐藏）");
        t.setTextColor(Color.parseColor(showSystem ? "#1565C0" : "#999999"));
    }

    private android.graphics.drawable.Drawable roundBg(int color, int radiusDp, int strokeDp) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        float r = radiusDp * getResources().getDisplayMetrics().density;
        g.setCornerRadius(r);
        if (strokeDp > 0) {
            g.setStroke((int) (strokeDp * getResources().getDisplayMetrics().density),
                    Color.parseColor("#E0E0E0"));
        }
        return g;
    }

    // ---------------- 关于页 ----------------

    /** 关于页（子页）：只讲版本、原理、隐私、依赖和免责，使用说明已拆到单独子页 */
    private View buildAboutPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        int pad = (int) (14 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        sv.addView(box);

        String ver = "1.0";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }

        box.addView(sectionTitle("信息"));
        LinearLayout info = card(box);
        if (!DEV_NAME.isEmpty()) {
            item(info, "\uD83D\uDC64", "开发者", DEV_NAME, null);
            divider(info);
        }
        item(info, "\u2139\uFE0F", "版本", "v" + ver, null);


        box.addView(sectionTitle("更新"));
        LinearLayout up = card(box);
        item(up, "\u2B07\uFE0F", "检查更新",
                GITHUB_REPO.isEmpty() ? "未配置仓库地址" : "查看 GitHub 上的最新版本",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (GITHUB_REPO.isEmpty()) {
                            Toast.makeText(MainActivity.this, "尚未配置仓库地址", Toast.LENGTH_SHORT).show();
                        } else {
                            openUrl("https://github.com/" + GITHUB_REPO + "/releases");
                        }
                    }
                });

        box.addView(sectionTitle("链接"));
        LinearLayout links = card(box);
        boolean first = true;
        if (!SITE_URL.isEmpty()) {
            item(links, "\uD83C\uDF10", "官网", SITE_TEXT.isEmpty() ? SITE_URL : SITE_TEXT,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { openUrl(SITE_URL); }
                    });
            first = false;
        }
        if (!GITHUB_REPO.isEmpty()) {
            if (!first) divider(links);
            item(links, "\uD83D\uDCD6", "源码", "github.com/" + GITHUB_REPO,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { openUrl("https://github.com/" + GITHUB_REPO); }
                    });
            first = false;
        }
        if (!GITHUB_REPO.isEmpty()) {
            if (!first) divider(links);
            item(links, "\uD83D\uDC1E", "反馈问题", null,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            openUrl("https://github.com/" + GITHUB_REPO + "/issues/new");
                        }
                    });
            first = false;
        }
        if (first) {
            item(links, "\uD83D\uDCD6", "链接", "未配置", null);
        }

        box.addView(sectionTitle("说明"));
        LinearLayout about = card(box);
        item(about, "\uD83D\uDD12", "原理",
                "优先以自身设备所有者（Device Owner）身份直接调用 DevicePolicyManager；没有 DO 时可借 Dhizuku 的委托范围工作", null);
        divider(about);
        item(about, "\uD83D\uDD12", "隐私", "不联网、不收集数据、无统计 SDK", null);
        divider(about);
        item(about, "\uD83D\uDCDA", "接口", "仅使用 Android 官方 DevicePolicyManager API", null);
        divider(about);
        item(about, "\uD83D\uDD17", "依赖：无（可选）",
                "权限来自本工具自身的设备所有者身份；没有 DO 时可选装 Dhizuku（委托）或 Shizuku（免 root 接管）", null);

        TextView foot = new TextView(this);
        foot.setText("本工具仅用于保护自己设备上的应用，请勿用于限制他人设备。");
        foot.setTextSize(11);
        foot.setTextColor(Color.parseColor("#999999"));
        foot.setPadding(6, 20, 6, 10);
        box.addView(foot);

        return sv;
    }

    // ---------------- 设置页与子页 ----------------

    /** 打开子页：顶部一条返回栏 + 内容，返回键也能退 */
    private void pushPage(String title, View page) {
        int dp = (int) getResources().getDisplayMetrics().density;

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackgroundColor(Color.parseColor("#F7F8FA"));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding((int) (6 * dp), statusBarHeight() + (int) (4 * dp), (int) (6 * dp), (int) (2 * dp));

        TextView back = new TextView(this);
        back.setText("\u2190");
        back.setTextSize(22);
        back.setTextColor(Color.parseColor("#1565C0"));
        back.setPadding((int) (10 * dp), (int) (6 * dp), (int) (16 * dp), (int) (6 * dp));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { popPage(); }
        });
        bar.addView(back);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(20);
        t.setTextColor(Color.parseColor("#1A1A1A"));
        bar.addView(t);

        wrap.addView(bar);
        wrap.addView(page, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        subHost.removeAllViews();
        subHost.addView(wrap);
        subHost.setVisibility(View.VISIBLE);
        subHost.bringToFront();
        if (tabBar != null) tabBar.setVisibility(View.GONE);
    }

    // ============ 静默安装 / 静默卸载（Device Owner 能力） ============

    /** 打开文件选择器挑一个 APK（备用路径） */
    private void pickApkToInstall() {
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK_APK);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开文件选择器：" + t, Toast.LENGTH_LONG).show();
        }
    }

    private static String humanSize(long n) {
        if (n >= 1048576L) return String.format(java.util.Locale.US, "%.1f MB", n / 1048576.0);
        if (n >= 1024L) return String.format(java.util.Locale.US, "%.0f KB", n / 1024.0);
        return n + " B";
    }

    private static String fmtTime(long ms) {
        return new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(new java.util.Date(ms));
    }

    /** 内置 APK 列表：直接列 Download 里的 apk，点一下静默安装，不跳系统文件选择器 */
    private View buildApkInstallPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (14 * d);
        box.setPadding(pad, pad, pad, pad);
        sv.addView(box);

        TextView tip = new TextView(this);
        tip.setText("Download 目录里的 APK，点一下直接装（有 root 走 pm install，没 root 走 PackageInstaller）。不跳系统文件选择器，也不弹系统安装器。");
        tip.setTextSize(12);
        tip.setTextColor(Color.parseColor("#999999"));
        tip.setPadding(6, 0, 6, (int) (8 * d));
        tip.setLineSpacing(0, 1.3f);
        box.addView(tip);

        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(listBox);

        listBox.removeAllViews();
        java.io.File dir = new java.io.File("/sdcard/Download");
        java.io.File[] arr = dir.listFiles();
        final java.util.List<java.io.File> apks = new java.util.ArrayList<java.io.File>();
        if (arr != null) {
            for (int i = 0; i < arr.length; i++) {
                if (arr[i].isFile() && arr[i].getName().toLowerCase().endsWith(".apk")) {
                    apks.add(arr[i]);
                }
            }
        }
        java.util.Collections.sort(apks, new java.util.Comparator<java.io.File>() {
            @Override public int compare(java.io.File a, java.io.File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        if (apks.isEmpty()) {
            TextView empty = new TextView(MainActivity.this);
            empty.setText(arr == null
                    ? "读不了 Download 目录：先在设置里给「所有文件访问」权限"
                    : "Download 里没有 .apk 文件");
            empty.setTextSize(13);
            empty.setTextColor(Color.parseColor("#999999"));
            empty.setPadding((int) (6 * d), (int) (16 * d), 0, 0);
            listBox.addView(empty);
        } else {
            LinearLayout c = card(listBox);
            for (int i = 0; i < apks.size(); i++) {
                final java.io.File f = apks.get(i);
                if (i > 0) divider(c);
                item(c, "\uD83D\uDCE6", f.getName(),
                        humanSize(f.length()) + "  ·  " + fmtTime(f.lastModified()),
                        new View.OnClickListener() {
                            @Override public void onClick(View v) { askInstallFile(f); }
                        });
            }
        }

        box.addView(bigButton("从文件选择器选 APK…", new View.OnClickListener() {
            @Override public void onClick(View v) { pickApkToInstall(); }
        }));
        return sv;
    }

    private void askInstallFile(final java.io.File f) {
        new AlertDialog.Builder(this)
                .setTitle("静默安装")
                .setMessage("直接安装？\n" + f.getName() + "  (" + humanSize(f.length()) + ")")
                .setPositiveButton("安装", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        doSilentInstallFile(f);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void doSilentInstallFile(final java.io.File f) {
        final String name = f.getName();
        toast("开始安装：" + name);
        new Thread(new Runnable() {
            @Override public void run() {
                String out = "";
                try {
                    String cache = getCacheDir().getAbsolutePath() + "/install.apk";
                    out = runRoot("cp \"" + f.getAbsolutePath() + "\" \"" + cache
                            + "\" && pm install -r \"" + cache + "\"", 180000);
                } catch (Throwable ignored) { }
                final String o = out;
                if (o.indexOf("Success") >= 0) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("安装成功：" + name); }
                    });
                    return;
                }
                if (o.length() == 0) {
                    // 没 root：走 PackageInstaller（DO 身份静默提交）
                    runOnUiThread(new Runnable() {
                        @Override public void run() { silentInstall(android.net.Uri.fromFile(f)); }
                    });
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() { toast("安装失败：" + o); }
                });
            }
        }).start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_APK && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            silentInstall(data.getData());
        }
    }

    /** 用 PackageInstaller 装 APK。作为 DO 持有 INSTALL_PACKAGES，不弹确认框 */
    private void silentInstall(android.net.Uri uri) {
        // 有 root 时直接让 pm 装，真正无弹窗
        try {
            java.io.File f = new java.io.File(getCacheDir(), "install.apk");
            java.io.InputStream is0 = getContentResolver().openInputStream(uri);
            java.io.OutputStream os0 = new java.io.FileOutputStream(f);
            byte[] b0 = new byte[65536];
            int n0;
            while ((n0 = is0.read(b0)) > 0) os0.write(b0, 0, n0);
            os0.close();
            is0.close();
            String out = runRoot("pm install -r \"" + f.getAbsolutePath() + "\"");
            Log.i(TAG, "root install: " + out);
            if (out.indexOf("Success") >= 0) {
                Toast.makeText(this, "安装成功", Toast.LENGTH_LONG).show();
                f.delete();
                return;
            }
            f.delete();
        } catch (Throwable ignored) {
        }
        java.io.InputStream in = null;
        android.content.pm.PackageInstaller.Session session = null;
        try {
            android.content.pm.PackageInstaller pi = getPackageManager().getPackageInstaller();
            android.content.pm.PackageInstaller.SessionParams sp =
                    new android.content.pm.PackageInstaller.SessionParams(
                            android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            int id = pi.createSession(sp);
            session = pi.openSession(id);
            in = getContentResolver().openInputStream(uri);
            java.io.OutputStream out = session.openWrite("base.apk", 0, -1);
            byte[] buf = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            out.flush();
            session.fsync(out);
            out.close();
            android.content.Intent r = new android.content.Intent(this, InstallResultReceiver.class);
            android.app.PendingIntent pend = android.app.PendingIntent.getBroadcast(this, id, r,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
                            | android.app.PendingIntent.FLAG_MUTABLE);
            session.commit(pend.getIntentSender());
            Toast.makeText(this, "开始安装（" + (total / 1024) + " KB）", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "安装失败：" + t, Toast.LENGTH_LONG).show();
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
            try { if (session != null) session.close(); } catch (Throwable ignored) { }
        }
    }

    /** 执行 root 命令，返回合并后的输出；没有 root 时返回空串。带 6 秒超时，防止 su 弹框时卡死界面 */
    private String runRoot(String cmd) { return runRoot(cmd, 6000); }

    private String runRoot(String cmd, final int timeoutMs) {
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", cmd);
            pb.redirectErrorStream(true);
            final Process p = pb.start();
            Thread watchdog = new Thread(new Runnable() {
                @Override public void run() {
                    try { Thread.sleep(timeoutMs); } catch (Throwable ignored) { }
                    try { p.destroy(); } catch (Throwable ignored) { }
                }
            });
            watchdog.setDaemon(true);
            watchdog.start();
            java.io.InputStream is = p.getInputStream();
            StringBuilder sb = new StringBuilder();
            byte[] b = new byte[4096];
            int n;
            while ((n = is.read(b)) > 0) sb.append(new String(b, 0, n));
            p.waitFor();
            is.close();
            return sb.toString().trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 让用户挑一个应用包名来卸载 */
    private void pickAppToUninstall() {
        try {
            java.util.List<ApplicationInfo> apps = getPackageManager().getInstalledApplications(0);
            final java.util.List<String> pkgs = new java.util.ArrayList<String>();
            for (int i = 0; i < apps.size(); i++) {
                ApplicationInfo ai = apps.get(i);
                String p = ai.packageName;
                if (p.equals(getPackageName())) continue;            // 不列自己
                if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;  // 只列第三方应用，防误删系统组件
                if ((ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) continue;
                pkgs.add(p);
            }
            java.util.Collections.sort(pkgs);
            new AlertDialog.Builder(this)
                    .setTitle("静默卸载（选包名）")
                    .setItems(pkgs.toArray(new String[0]),
                            new android.content.DialogInterface.OnClickListener() {
                                @Override public void onClick(android.content.DialogInterface d, int which) {
                                    askUninstall(pkgs.get(which));
                                }
                            })
                    .setNegativeButton("取消", null)
                    .show();
        } catch (Throwable t) {
            Toast.makeText(this, "读取应用列表失败：" + t, Toast.LENGTH_LONG).show();
        }
    }

    /** 卸载前确认 */
    private void askUninstall(final String pkg) {
        boolean sys = false;
        try {
            sys = (getPackageManager().getApplicationInfo(pkg, 0).flags
                    & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Throwable ignored) { }
        String msg = "确定卸载？\n" + pkg;
        if (sys) msg += "\n\n系统应用：只对当前用户卸载，数据保留。恢复命令（root）：\ncmd package install-existing --user 0 " + pkg;
        new AlertDialog.Builder(this)
                .setTitle("静默卸载")
                .setMessage(msg)
                .setPositiveButton("卸载", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        doSilentUninstall(pkg);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 真正执行卸载。受「禁止卸载」保护的应用会被系统拒绝 —— 这里只报错，不绕过 */
    private void doSilentUninstall(String pkg) {
        boolean sys = false;
        try {
            sys = (getPackageManager().getApplicationInfo(pkg, 0).flags
                    & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Throwable ignored) { }
        String out = runRoot(sys ? "pm uninstall -k --user 0 " + pkg : "pm uninstall " + pkg, 30000);
        if (out.indexOf("Success") >= 0) {
            Toast.makeText(this, "已卸载：" + pkg, Toast.LENGTH_LONG).show();
            return;
        }
        if (out.length() == 0) {
            // 没有 root，退回会话式卸载
            try {
                android.content.Intent r = new android.content.Intent(this, InstallResultReceiver.class);
                android.app.PendingIntent pend = android.app.PendingIntent.getBroadcast(this, 2, r,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT
                                | android.app.PendingIntent.FLAG_MUTABLE);
                getPackageManager().getPackageInstaller().uninstall(pkg, pend.getIntentSender());
                return;
            } catch (Throwable t) {
                Toast.makeText(this, "卸载失败：" + t, Toast.LENGTH_LONG).show();
                return;
            }
        }
        Toast.makeText(this, "卸载失败：" + out, Toast.LENGTH_LONG).show();
    }

    /** 静默卸载：带搜索的第三方应用列表 */
    private View buildSilentUninstallPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F2F3F5"));
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (12 * d);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(roundBg(Color.parseColor("#EDEDED"), 22, 0));
        searchBox.setPadding((int) (14 * d), 0, (int) (14 * d), 0);
        TextView sIcon = new TextView(this);
        sIcon.setText("\uD83D\uDD0D");
        sIcon.setTextSize(15);
        sIcon.setPadding(0, 0, (int) (8 * d), 0);
        searchBox.addView(sIcon);
        final EditText et = new EditText(this);
        et.setHint("搜索应用名或包名");
        et.setSingleLine(true);
        et.setTextSize(14);
        et.setBackground(null);
        et.setPadding(0, 0, 0, 0);
        searchBox.addView(et, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (44 * d));
        slp.bottomMargin = (int) (4 * d);
        root.addView(searchBox, slp);

        // 「显示系统应用」开关：打开后可卸载预装/运营商组件（如 com.vivo.devicereg）
        final boolean[] showSys = {getSharedPreferences(PREF, MODE_PRIVATE)
                .getBoolean("uninstall_show_system", false)};
        final TextView sysToggle = new TextView(this);
        sysToggle.setTextSize(12);
        sysToggle.setPadding(6, 0, 6, (int) (6 * d));
        final Runnable[] render = new Runnable[1];
        final Runnable sysStyle = new Runnable() {
            @Override public void run() {
                sysToggle.setText(showSys[0]
                        ? "\u2713 已显示系统应用（点击隐藏）"
                        : "显示系统应用（当前隐藏）");
                sysToggle.setTextColor(Color.parseColor(showSys[0] ? "#1565C0" : "#999999"));
            }
        };
        sysStyle.run();
        sysToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showSys[0] = !showSys[0];
                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                        .putBoolean("uninstall_show_system", showSys[0]).apply();
                sysStyle.run();
                if (render[0] != null) render[0].run();
            }
        });
        root.addView(sysToggle);

        final java.util.List<String[]> items = new java.util.ArrayList<String[]>();
        PackageManager pm = getPackageManager();
        java.util.List<ApplicationInfo> all = pm.getInstalledApplications(0);
        for (int i = 0; i < all.size(); i++) {
            ApplicationInfo ai = all.get(i);
            if (ai.packageName.equals(getPackageName())) continue;
            boolean sys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    || (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            String label;
            try {
                label = String.valueOf(pm.getApplicationLabel(ai));
            } catch (Throwable t) {
                label = ai.packageName;
            }
            items.add(new String[]{label, ai.packageName, sys ? "1" : "0"});
        }
        java.util.Collections.sort(items, new Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                return a[0].compareToIgnoreCase(b[0]);
            }
        });

        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.addView(listBox);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        render[0] = new Runnable() {
            @Override public void run() {
                String q = et.getText().toString().trim().toLowerCase();
                listBox.removeAllViews();
                LinearLayout c = card(listBox);
                int shown = 0;
                for (int i = 0; i < items.size(); i++) {
                    final String[] it = items.get(i);
                    boolean sys = "1".equals(it[2]);
                    if (sys && !showSys[0]) continue;
                    if (q.length() > 0
                            && it[0].toLowerCase().indexOf(q) < 0
                            && it[1].toLowerCase().indexOf(q) < 0) continue;
                    if (shown > 0) divider(c);
                    shown++;
                    item(c, sys ? "\u2699\uFE0F" : "\uD83D\uDCE6", it[0],
                            it[1] + (sys ? "  ·  系统" : ""), new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    askUninstall(it[1]);
                                }
                            });
                }
                if (shown == 0) {
                    TextView empty = new TextView(MainActivity.this);
                    empty.setText("没有匹配的应用");
                    empty.setTextSize(13);
                    empty.setTextColor(Color.parseColor("#999999"));
                    empty.setPadding((int) (14 * d), (int) (24 * d), 0, 0);
                    listBox.addView(empty);
                }
            }
        };
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { render[0].run(); }
        });
        render[0].run();
        return root;
    }

    /** 安装与卸载：跟在策略开关同一页，属于「工具调试」类操作 */
    private void addInstallSection(LinearLayout box) {
        box.addView(sectionTitle("安装与卸载"));
        LinearLayout c = card(box);
        item(c, "\uD83D\uDCE6", "静默安装 APK",
                "从 Download 选 APK，直接装",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        pushPage("静默安装 APK", buildApkInstallPage());
                    }
                });
        divider(c);
        item(c, "\uD83D\uDDD1\uFE0F", "静默卸载应用",
                "无确认弹窗",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        pushPage("静默卸载", buildSilentUninstallPage());
                    }
                });
    }

    private View buildSettingsPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        int pad = (int) (14 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad + statusBarHeight(), pad, pad);
        sv.addView(box);

        TextView head = new TextView(this);
        head.setText("设置");
        head.setTextSize(24);
        head.setTextColor(Color.parseColor("#1A1A1A"));
        head.setPadding(6, 10, 0, 0);
        box.addView(head);

        String ver = "1.0";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }

        box.addView(sectionTitle("安全"));
        LinearLayout secCard = card(box);
        final TextView pwState = new TextView(this);
        pwState.setTextSize(12);
        pwState.setTextColor(Color.parseColor("#999999"));
        itemCustom(secCard, "\uD83D\uDD10", "密码与保护",
                "解除锁定需要密码", pwState,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        pushPage("密码与保护", buildPasswordPage());
                    }
                });
        pwState.setText(hasPassword() ? "已开启" : "未开启");

        box.addView(sectionTitle("设备"));
        LinearLayout devCard = card(box);
        item(devCard, "\uD83D\uDC51", "设备所有者",
                isDeviceOwner() ? "本工具就是设备所有者" : "还不是设备所有者，点这里接管",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        pushPage("设备所有者", buildOwnerPage());
                    }
                });

        box.addView(sectionTitle("信息"));
        LinearLayout infoCard = card(box);
        item(infoCard, "\u2139\uFE0F", "关于",
                "v" + ver, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        pushPage("关于", buildAboutPage());
                    }
                });

        return sv;
    }

    /** 密码与恢复码：设置入口和说明放在同一页 */
    private View buildPasswordPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        int pad = (int) (14 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        sv.addView(box);

        LinearLayout c1 = card(box);
        final TextView state = new TextView(this);
        state.setTextSize(12);
        state.setTextColor(Color.parseColor("#999999"));
        itemCustom(c1, "\uD83D\uDD10", "密码保护",
                "开启后，解除锁定需要密码", state,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { passwordDialog(); }
                });
        state.setText(hasPassword() ? "已开启" : "未开启");

        Button b = bigButton("设置 / 修改密码", new View.OnClickListener() {
            @Override public void onClick(View v) {
                passwordDialog();
                state.setText(hasPassword() ? "已开启" : "未开启");
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (18 * getResources().getDisplayMetrics().density);
        box.addView(b, lp);

        box.addView(sectionTitle("说明"));
        LinearLayout c2 = card(box);
        item(c2, "\uD83D\uDD11", "恢复码",
                "设置密码时会显示一次 8 位恢复码，忘记密码时用它重置，请抄下来保存。", null);
        divider(c2);
        item(c2, "\uD83D\uDEE1\uFE0F", "数据被清除后",
                "设过密码的话，清除应用数据后重开会要求输入恢复码，防止用清数据绕过。", null);
        divider(c2);
        item(c2, "\u2139\uFE0F", "不设密码会怎样",
                "一切操作直接生效，别人拿到手机就能解开锁定。只求防误卸载可以不开。", null);

        return sv;
    }

    /** 使用说明：原来挤在「关于」里的教程，单独一页 */
    private View buildUsagePage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        int pad = (int) (14 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        sv.addView(box);

        LinearLayout c = card(box);
        item(c, "\uD83D\uDD0D", "先看身份",
                "「设备」页顶部会显示三种状态：本工具就是设备所有者 / 已通过 Dhizuku 获得授权 / 还没有权限来源。", null);
        divider(c);
        item(c, "\uD83D\uDC51", "拿到权限",
                "有设备所有者：「设备」→「设备所有者管理」→ 激活方式三选一（Shizuku / root / adb）；没有的话可走「Dhizuku 授权」。", null);
        divider(c);
        item(c, "\uD83D\uDD12", "锁定应用",
                "「应用」页点任意应用到详情页：禁止卸载 / 冻结 / 隐藏，三行开关随时可关。", null);
        divider(c);
        item(c, "\uD83D\uDD11", "撤运行时权限",
                "同一个详情页下方列出相机、麦克风等权限，点一下在「已允许 / 未授予」之间切换。", null);
        divider(c);
        item(c, "\uD83D\uDCD1", "系统应用",
                "应用列表默认不显示系统应用；搜索框下的「显示系统应用」可开启。", null);
        divider(c);
        item(c, "\u2699\uFE0F", "全局策略",
                "「设备」页 →「工具调试」：禁相机、禁截图录屏、禁 USB、禁恢复出厂、锁屏、重启等。", null);
        divider(c);
        item(c, "\uD83D\uDD0E", "安全排查（2.1.0）",
                "「应用」页底部 →「安全排查」：列出设备所有者、设备管理员、无障碍、使用情况访问、悬浮窗、通知使用权，"
                        + "并标出「疑似管控软件」；可撤销管理员、清空无障碍、跳到应用页处置。", null);
        divider(c);
        item(c, "\uD83D\uDD10", "密码（可选）",
                "设置后，「解除锁定」与「释放设备所有者」需要密码；其余操作直接生效。", null);
        divider(c);
        item(c, "\uD83D\uDD11", "恢复码",
                "设置密码时会显示一次 8 位恢复码。忘记密码时用它重置，务必留存。", null);
        divider(c);
        item(c, "\uD83D\uDEE1\uFE0F", "数据被清除后",
                "设过密码的话，清除应用数据后重开会要求输入恢复码，防止用清数据绕过。", null);

        return sv;
    }

    private TextView sectionTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setTextColor(Color.parseColor("#888888"));
        t.setPadding(8, 22, 0, 8);
        return t;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundBg(Color.WHITE, 16, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        parent.addView(c, lp);
        return c;
    }

    private void divider(LinearLayout parent) {
        View v = new View(this);
        v.setBackgroundColor(Color.parseColor("#F0F0F0"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) getResources().getDisplayMetrics().density);
        lp.leftMargin = (int) (52 * getResources().getDisplayMetrics().density);
        parent.addView(v, lp);
    }

    private void item(LinearLayout parent, String emoji, String title, String subtitle,
                      View.OnClickListener click) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding((int) (14 * d), (int) (14 * d), (int) (14 * d), (int) (14 * d));

        TextView ic = new TextView(this);
        ic.setText(SHOW_ITEM_ICONS ? emoji : "");
        ic.setTextSize(17);
        ic.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                (int) (26 * d), ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.rightMargin = (int) (12 * d);
        row.addView(ic, ilp);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextSize(15);
        t1.setTextColor(Color.parseColor("#1A1A1A"));
        mid.addView(t1);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView t2 = new TextView(this);
            t2.setText(subtitle);
            t2.setTextSize(12);
            t2.setTextColor(Color.parseColor("#999999"));
            t2.setPadding(0, (int) (2 * d), 0, 0);
            mid.addView(t2);
        }

        if (click != null) {
            TextView arrow = new TextView(this);
            arrow.setText("\u203A");
            arrow.setTextSize(20);
            arrow.setTextColor(Color.parseColor("#CCCCCC"));
            row.addView(arrow);
            row.setOnClickListener(click);
        }
        parent.addView(row);
    }

    private void toggleSelf(boolean nowLocked, TextView state) {
        try {
            dpm.setUninstallBlocked(null, getPackageName(), !nowLocked);
            Toast.makeText(MainActivity.this,
                    nowLocked ? "本工具已解锁" : "本工具已锁定", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(MainActivity.this, "操作失败：没有委托权限", Toast.LENGTH_SHORT).show();
        }
        refreshSelfState(state);
    }

    private void refreshSelfState(TextView state) {
        boolean locked = isLocked(getPackageName());
        state.setText(locked ? "已锁定 🔒" : "未锁定");
        state.setTextColor(locked ? Color.parseColor("#FF8F00") : Color.parseColor("#999999"));
    }

    private void itemCustom(LinearLayout parent, String emoji, String title, String subtitle,
                            TextView stateView, View.OnClickListener click) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding((int) (14 * d), (int) (14 * d), (int) (14 * d), (int) (14 * d));

        TextView ic = new TextView(this);
        ic.setText(SHOW_ITEM_ICONS ? emoji : "");
        ic.setTextSize(17);
        ic.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                (int) (26 * d), ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.rightMargin = (int) (12 * d);
        row.addView(ic, ilp);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextSize(15);
        t1.setTextColor(Color.parseColor("#1A1A1A"));
        mid.addView(t1);

        if (subtitle != null) {
            TextView t2 = new TextView(this);
            t2.setText(subtitle);
            t2.setTextSize(12);
            t2.setTextColor(Color.parseColor("#999999"));
            t2.setPadding(0, (int) (2 * d), 0, 0);
            mid.addView(t2);
        }
        if (stateView != null) {
            mid.addView(stateView);
        }

        if (click != null) {
            // 可点进去的条目统一带右箭头，避免"有的有、有的没有"
            TextView arrow = new TextView(this);
            arrow.setText("\u203A");
            arrow.setTextSize(18);
            arrow.setTextColor(Color.parseColor("#C0C4CC"));
            arrow.setPadding((int) (8 * d), 0, 0, 0);
            row.addView(arrow);
            row.setOnClickListener(click);
        }
        parent.addView(row);
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- 底部标签栏 ----------------

    private int navBarHeight() {
        int id = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    private View buildTabBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.WHITE);
        float dd = getResources().getDisplayMetrics().density;
        int h = (int) (64 * dd);
        bar.setPadding(0, (int) (6 * dd), 0, navBarHeight());

        String[] icons = {"\uD83D\uDCF1", "\uD83D\uDCE6", "\u2699\uFE0F"};
        String[] names = {"设备", "应用", "设置"};
        tabTexts = new TextView[names.length];
        tabIcons = new TextView[names.length];
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { switchTab(idx); }
            });

            TextView ic = new TextView(this);
            ic.setText(icons[i]);
            ic.setTextSize(18);
            ic.setGravity(Gravity.CENTER);
            item.addView(ic);
            tabIcons[i] = ic;

            TextView tv = new TextView(this);
            tv.setText(names[i]);
            tv.setTextSize(11);
            tv.setGravity(Gravity.CENTER);
            item.addView(tv);
            tabTexts[i] = tv;

            bar.addView(item, new LinearLayout.LayoutParams(0, h, 1f));
        }
        return bar;
    }

    private void popPage() {
        if (subHost == null) return;
        subHost.removeAllViews();
        subHost.setVisibility(View.GONE);
        if (tabBar != null) tabBar.setVisibility(View.VISIBLE);
    }

    @Override
    public void onBackPressed() {
        if (subHost != null && subHost.getVisibility() == View.VISIBLE) {
            popPage();
            return;
        }
        super.onBackPressed();
    }

    private void switchTab(int idx) {
        tab = idx;
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            tabTexts[i].setTextColor(i == idx
                    ? Color.parseColor("#1565C0") : Color.parseColor("#888888"));
            if (tabIcons != null && tabIcons[i] != null) {
                tabIcons[i].setAlpha(i == idx ? 1f : 0.4f);
            }
        }
        if (idx == TAB_APP) {
            buildList();
            if (search != null) search.clearFocus();
            if (appScroll != null) {
                appScroll.post(new Runnable() {
                    @Override public void run() { appScroll.scrollTo(0, 0); }
                });
            }
        }
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : (int) (24 * getResources().getDisplayMetrics().density);
    }

    private Button bigButton(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (6 * getResources().getDisplayMetrics().density);
        b.setLayoutParams(lp);
        return b;
    }

    private void showNotice() {
        new AlertDialog.Builder(this)
                .setTitle("使用前必读")
                .setMessage("本工具直接以「设备所有者」身份运行。\n\n"
                        + "1. 切到「应用」页，点应用卡片即可锁定（再点一次取消）\n"
                        + "2. 锁定后这些应用在系统设置里无法卸载\n\n"
                        + "本工具不联网、不收集任何数据。")
                .setPositiveButton("我明白了", null)
                .show();
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(KEY_NOTICE, true).apply();
    }

    // ---------------- 列表 ----------------

    private void loadApps() {
        new Thread(new Runnable() {
            @Override public void run() {
                PackageManager pm = getPackageManager();
                List<String[]> found = new ArrayList<>();
                for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                    if (getPackageName().equals(ai.packageName)) continue;
                    if (!showSystem && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                    String label;
                    try {
                        label = String.valueOf(pm.getApplicationLabel(ai));
                    } catch (Throwable t) {
                        label = ai.packageName;
                    }
                    int dc = 0;
                    boolean hasDangerous = false;
                    try {
                        android.content.pm.PackageInfo pi = pm.getPackageInfo(
                                ai.packageName, PackageManager.GET_PERMISSIONS);
                        if (pi.requestedPermissions != null) {
                            for (String p : pi.requestedPermissions) {
                                try {
                                    android.content.pm.PermissionInfo info =
                                            pm.getPermissionInfo(p, 0);
                                    if ((info.protectionLevel
                                            & android.content.pm.PermissionInfo.PROTECTION_DANGEROUS) != 0
                                            && p.startsWith("android.permission.")) {
                                        hasDangerous = true;
                                        if (pm.checkPermission(p, ai.packageName)
                                                == PackageManager.PERMISSION_GRANTED) dc++;
                                    }
                                } catch (Throwable ignored) { }
                            }
                        }
                    } catch (Throwable ignored) { }
                    // 系统包若连一个危险权限都没声明（详情页「权限」页是空的），不列出来
                    if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && !hasDangerous) continue;
                    dangerCounts.put(ai.packageName, dc);
                    found.add(new String[]{ai.packageName, label});
                }
                Collections.sort(found, new Comparator<String[]>() {
                    @Override public int compare(String[] a, String[] b) {
                        return a[1].compareToIgnoreCase(b[1]);
                    }
                });
                synchronized (apps) {
                    apps.clear();
                    apps.addAll(found);
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() { buildList(); }
                });
            }
        }).start();
    }

    private void buildList() {
        if (listBox == null) return;
        listBox.removeAllViews();
        List<String[]> snapshot;
        synchronized (apps) {
            snapshot = new ArrayList<>(apps);
        }
        // 按危险等级从高到低排（同等危险级别时已锁的在前，再按名称）
        final List<String[]> snap = snapshot;
        Collections.sort(snapshot, new Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                Integer da = dangerCounts.get(a[0]);
                Integer db = dangerCounts.get(b[0]);
                int ia = da == null ? 0 : da.intValue();
                int ib = db == null ? 0 : db.intValue();
                if (ia != ib) return ib - ia;
                boolean la = isLocked(a[0]);
                boolean lb = isLocked(b[0]);
                if (la != lb) return la ? -1 : 1;
                return a[1].compareToIgnoreCase(b[1]);
            }
        });
        PackageManager pm = getPackageManager();
        float d = getResources().getDisplayMetrics().density;
        int shown = 0;
        for (String[] item : snapshot) {
            final String pkg = item[0];
            final String label = item[1];
            if (!filter.isEmpty()
                    && !label.toLowerCase().contains(filter)
                    && !pkg.toLowerCase().contains(filter)) {
                continue;
            }
            final boolean locked = isLocked(pkg);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(roundBg(Color.WHITE, 16, 0));
            card.setElevation(1f * d);
            int cp = (int) (11 * d);
            card.setPadding(cp, cp, cp, cp);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = (int) (6 * d);

            android.widget.ImageView icon = new android.widget.ImageView(this);
            try {
                icon.setImageDrawable(pm.getApplicationIcon(pkg));
            } catch (Throwable ignored) {
                icon.setImageDrawable(roundBg(Color.LTGRAY, 10, 0));
            }
            card.addView(icon, new LinearLayout.LayoutParams((int) (40 * d), (int) (40 * d)));

            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mlp.leftMargin = (int) (12 * d);
            card.addView(mid, mlp);

            TextView name = new TextView(this);
            name.setText(label);
            name.setTextSize(15);
            name.setTextColor(Color.parseColor("#1A1A1A"));
            mid.addView(name);

            TextView pkgView = new TextView(this);
            pkgView.setText(pkg);
            pkgView.setTextSize(10);
            pkgView.setTextColor(Color.parseColor("#999999"));
            mid.addView(pkgView);

            Integer dcObj = dangerCounts.get(pkg);
            if (dcObj != null) {
                int dc = dcObj.intValue();
                String lv = dc >= 8 ? "高" : (dc >= 3 ? "中" : (dc >= 1 ? "低" : "无"));
                String fg = dc >= 8 ? "#C62828" : (dc >= 3 ? "#EF6C00" : (dc >= 1 ? "#1565C0" : "#999999"));
                String bg = dc >= 8 ? "#FFEBEE" : (dc >= 3 ? "#FFF3E0" : (dc >= 1 ? "#E3F2FD" : "#F5F5F5"));
                TextView dtag = new TextView(this);
                dtag.setText("危险 " + lv);
                dtag.setTextSize(10);
                dtag.setTextColor(Color.parseColor(fg));
                dtag.setPadding((int) (6 * d), (int) (2 * d), (int) (6 * d), (int) (2 * d));
                dtag.setBackground(roundBg(Color.parseColor(bg), 6, 0));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.rightMargin = (int) (6 * d);
                card.addView(dtag, dlp);
            }

            if (locked) {
                TextView badge = new TextView(this);
                badge.setText("已锁");
                badge.setTextSize(11);
                badge.setTextColor(Color.WHITE);
                badge.setPadding((int) (8 * d), (int) (2 * d), (int) (8 * d), (int) (2 * d));
                badge.setBackground(roundBg(Color.parseColor("#FF8F00"), 6, 0));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.rightMargin = (int) (8 * d);
                card.addView(badge, blp);
            }

            TextView arrow = new TextView(this);
            arrow.setText("›");
            arrow.setTextSize(22);
            arrow.setTextColor(Color.parseColor("#CCCCCC"));
            card.addView(arrow);

            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    pushPage(label, buildAppDetailPage(pkg, label));
                }
            });
            listBox.addView(card, clp);
            shown++;
        }
        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(apps.isEmpty() ? "正在读取应用列表…" : "没有匹配的应用");
            empty.setTextColor(Color.GRAY);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(10, 60, 10, 60);
            listBox.addView(empty);
        }
        if (appScroll != null) {
            appScroll.post(new Runnable() {
                @Override public void run() { syncThumb(); }
            });
        }
    }

    private void toggleLock(String pkg, String label, boolean nowLocked) {
        try {
            dpm.setUninstallBlocked(null, pkg, !nowLocked);
            toast((nowLocked ? "已解锁：" : "已锁定：") + label);
            log((nowLocked ? "解锁 " : "锁定 ") + label);
        } catch (Throwable t) {
            toast("操作失败：" + shortMsg(t));
            log("失败：" + shortMsg(t));
        }
        buildList();
    }

    // ---------------- 应用详情 --------------

    private boolean isSuspended(String pkg) {
        try {
            return dpm.isPackageSuspended(null, pkg);
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean isHidden(String pkg) {
        try {
            return dpm.isApplicationHidden(null, pkg);
        } catch (Throwable t) {
            return false;
        }
    }

    private View buildAppDetailPage(final String pkg, final String label) {
        return buildAppDetailPage(pkg, label, 0);
    }

    private View buildAppDetailPage(final String pkg, final String label, int initTab) {
        final float d = getResources().getDisplayMetrics().density;
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        int pad = (int) (14 * d);
        box.setPadding(pad, pad, pad, pad);
        sv.addView(box);

        // ---- 头部：图标 + 名称 + 版本·包名 ----
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        try {
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
            head.addView(iv, new LinearLayout.LayoutParams((int) (52 * d), (int) (52 * d)));
        } catch (Throwable ignored) {
        }
        LinearLayout hmid = new LinearLayout(this);
        hmid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hlp.leftMargin = (int) (12 * d);
        TextView nm = new TextView(this);
        nm.setText(label);
        nm.setTextSize(20);
        nm.setTextColor(Color.parseColor("#1A1A1A"));
        String ver = "";
        try {
            String v = getPackageManager().getPackageInfo(pkg, 0).versionName;
            if (v != null) ver = v + " · ";
        } catch (Throwable ignored) {
        }
        TextView pk = new TextView(this);
        pk.setText(ver + pkg);
        pk.setTextSize(11);
        pk.setTextColor(Color.parseColor("#999999"));
        hmid.addView(nm);
        hmid.addView(pk);
        head.addView(hmid, hlp);
        box.addView(head);

        // ---- 状态标签 ----
        boolean isSystem = false;
        try {
            isSystem = (getPackageManager().getApplicationInfo(pkg, 0).flags
                    & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Throwable ignored) {
        }
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, (int) (8 * d), 0, (int) (8 * d));
        chips.addView(chipView(isSystem ? "系统应用" : "用户应用", "#999999", "#EEEEEE"));
        chips.addView(chipView(isSuspended(pkg) ? "已冻结" : "未冻结", "#999999", "#EEEEEE"));
        boolean enabledNow = true;
        try {
            int setting = getPackageManager().getApplicationEnabledSetting(pkg);
            enabledNow = setting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    && setting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER;
        } catch (Throwable ignored) {
        }
        chips.addView(chipView(enabledNow ? "已启用" : "已禁用",
                enabledNow ? "#2E7D32" : "#C62828",
                enabledNow ? "#E8F5E9" : "#FFEBEE"));
        if (isHidden(pkg)) chips.addView(chipView("已隐藏", "#1565C0", "#E3F2FD"));
        box.addView(chips);

        // ---- 操作按钮 ----
        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setPadding(0, 0, 0, (int) (10 * d));
        acts.addView(detailBtn("启动", "#1A1A1A", new View.OnClickListener() {
            @Override public void onClick(View v) { launchApp(pkg); }
        }));
        acts.addView(detailBtn("冻结", "#1A1A1A", new View.OnClickListener() {
            @Override public void onClick(View v) { showFreezeDialog(pkg, label); }
        }));
        acts.addView(detailBtn("禁用", "#1A1A1A", new View.OnClickListener() {
            @Override public void onClick(View v) { confirmDisable(pkg, label); }
        }));
        acts.addView(detailBtn("卸载", "#C62828", new View.OnClickListener() {
            @Override public void onClick(View v) { askUninstall(pkg); }
        }));
        box.addView(acts);

        // ---- 标签页 ----
        final String[] tabs = {"概览", "权限", "组件", "AppOps", "应用数据", "备份恢复"};
        final LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.addView(tabRow);
        final LinearLayout tabContent = new LinearLayout(this);
        tabContent.setOrientation(LinearLayout.VERTICAL);
        final TextView[] tabViews = new TextView[tabs.length];
        final int[] curTab = {initTab};
        final Runnable[] showTab = new Runnable[1];
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            TextView tv = new TextView(this);
            tv.setText(tabs[i]);
            tv.setTextSize(13);
            tv.setPadding((int) (12 * d), (int) (8 * d), (int) (12 * d), (int) (8 * d));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    curTab[0] = idx;
                    showTab[0].run();
                }
            });
            tabViews[i] = tv;
            tabRow.addView(tv);
        }
        showTab[0] = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < tabViews.length; i++) {
                    tabViews[i].setTextColor(Color.parseColor(i == curTab[0] ? "#1565C0" : "#999999"));
                }
                tabContent.removeAllViews();
                if (curTab[0] == 0) buildDetailOverview(tabContent, pkg, label, d);
                else if (curTab[0] == 1) addPermissionSection(tabContent, pkg, label, d);
                else if (curTab[0] == 2) buildDetailComponents(tabContent, pkg, d);
                else if (curTab[0] == 3) buildDetailAppOps(tabContent, pkg, d);
                else if (curTab[0] == 4) buildDetailData(tabContent, pkg, label, d);
                else buildDetailBackup(tabContent, pkg, d);
            }
        };
        box.addView(tabScroll);
        box.addView(tabContent);
        showTab[0].run();
        return sv;
    }

    // ---- 应用详情页辅助 ----

    /** 大胶囊面板：圆角 26 的浅色面板 + 标题，返回内容容器 */
    private LinearLayout capsulePanel(LinearLayout parent, String title, String bgHex) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundBg(Color.parseColor(bgHex), 26, 0));
        int p = (int) (16 * d);
        panel.setPadding(p, (int) (14 * d), p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (14 * d);
        parent.addView(panel, lp);
        if (title != null && title.length() > 0) {
            TextView t = new TextView(this);
            t.setText(title);
            t.setTextSize(14);
            t.setTextColor(Color.parseColor("#1A1A1A"));
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            t.setPadding((int) (4 * d), 0, 0, (int) (10 * d));
            panel.addView(t);
        }
        return panel;
    }

    private LinearLayout pillRow(LinearLayout parent) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (8 * d);
        parent.addView(row, lp);
        return row;
    }

    private TextView pillItem(LinearLayout row, String text, String bgHex, String colorHex,
                              View.OnClickListener click) {
        float d = getResources().getDisplayMetrics().density;
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(Color.parseColor(colorHex));
        t.setGravity(Gravity.CENTER);
        t.setPadding((int) (6 * d), (int) (11 * d), (int) (6 * d), (int) (11 * d));
        t.setBackground(roundBg(Color.parseColor(bgHex), 22, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = (int) (4 * d);
        lp.rightMargin = (int) (4 * d);
        t.setLayoutParams(lp);
        if (click != null) t.setOnClickListener(click);
        return t;
    }

    private TextView pillBtn(String text, String bgHex, String colorHex, View.OnClickListener click) {
        float d = getResources().getDisplayMetrics().density;
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(Color.parseColor(colorHex));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, (int) (9 * d), 0, (int) (9 * d));
        t.setBackground(roundBg(Color.parseColor(bgHex), 20, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = (int) (4 * d);
        lp.rightMargin = (int) (4 * d);
        t.setLayoutParams(lp);
        t.setOnClickListener(click);
        return t;
    }

    private TextView chipView(String text, String colorHex, String bgHex) {
        float d = getResources().getDisplayMetrics().density;
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11);
        t.setTextColor(Color.parseColor(colorHex));
        t.setBackground(roundBg(Color.parseColor(bgHex), 10, 0));
        t.setPadding((int) (8 * d), (int) (2 * d), (int) (8 * d), (int) (2 * d));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = (int) (6 * d);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView detailBtn(String text, String colorHex, View.OnClickListener click) {
        float d = getResources().getDisplayMetrics().density;
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(Color.parseColor(colorHex));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, (int) (10 * d), 0, (int) (10 * d));
        t.setBackground(roundBg(Color.parseColor("#EFEFEF"), 12, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = (int) (4 * d);
        lp.rightMargin = (int) (4 * d);
        t.setLayoutParams(lp);
        t.setOnClickListener(click);
        return t;
    }

    private void launchApp(String pkg) {
        try {
            android.content.Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) { toast("该应用没有启动入口"); return; }
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast("启动失败：" + shortMsg(t));
        }
    }

    /** 冻结方式：禁用 / 暂停 / 隐藏 */
    private void showFreezeDialog(final String pkg, final String label) {
        final String[] items = {
                "禁用 (Disable)　系统级禁用，阻止应用启动",
                "暂停 (Suspend)　系统级暂停，限制使用但保留数据",
                "隐藏 (Hide)　隐藏后应用从列表消失"
        };
        final int[] pick = {0};
        new AlertDialog.Builder(this)
                .setTitle("冻结方式")
                .setSingleChoiceItems(items, 0, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int which) {
                        pick[0] = which;
                    }
                })
                .setPositiveButton("确定", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int which) {
                        if (pick[0] == 0) doDisable(pkg, label);
                        else if (pick[0] == 1) setSuspended(pkg, label, true);
                        else setHidden(pkg, label, true);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void doDisable(final String pkg, final String label) {
        new Thread(new Runnable() {
            @Override public void run() {
                final String out = runShell("pm disable-user --user 0 " + pkg);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        log("禁用 " + pkg + "\n" + out);
                        toast(out.contains("disabled") ? "已禁用：" + label : "失败，见日志");
                        refreshDetail(pkg, label);
                    }
                });
            }
        }).start();
    }

    private void confirmDisable(final String pkg, final String label) {
        new AlertDialog.Builder(this)
                .setTitle("禁用 " + label + "？")
                .setMessage("pm disable-user --user 0 " + pkg)
                .setPositiveButton("禁用", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int w) {
                        doDisable(pkg, label);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void buildDetailOverview(LinearLayout parent, final String pkg, final String label, float d) {
        parent.addView(sectionTitle("保护"));
        LinearLayout c = card(parent);
        final boolean locked = isLocked(pkg);
        final TextView st1 = new TextView(this);
        st1.setTextSize(12);
        st1.setText(locked ? "已锁定" : "未锁定");
        st1.setTextColor(Color.parseColor(locked ? "#FF8F00" : "#999999"));
        itemCustom(c, "\uD83D\uDD12", "禁止卸载", null, st1,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (locked) {
                            requirePassword(new Runnable() {
                                @Override public void run() {
                                    toggleLock(pkg, label, true);
                                    refreshDetail(pkg, label);
                                }
                            });
                        } else {
                            toggleLock(pkg, label, false);
                            refreshDetail(pkg, label);
                        }
                    }
                });

        parent.addView(sectionTitle("概览"));
        LinearLayout c2 = card(parent);
        String dataDir = "—", apkPath = "—", installSrc = "—";
        long firstInstall = 0, lastUpdate = 0;
        try {
            ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
            dataDir = ai.dataDir;
            apkPath = ai.sourceDir;
        } catch (Throwable ignored) {
        }
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
            firstInstall = pi.firstInstallTime;
            lastUpdate = pi.lastUpdateTime;
        } catch (Throwable ignored) {
        }
        try {
            android.content.pm.InstallSourceInfo isi = getPackageManager().getInstallSourceInfo(pkg);
            String ip = isi.getInstallingPackageName();
            if (ip != null) installSrc = ip;
        } catch (Throwable ignored) {
        }
        item(c2, "", "数据目录", dataDir, null);
        divider(c2);
        item(c2, "", "APK 路径", apkPath, null);
        divider(c2);
        item(c2, "", "首次安装", fmtTime2(firstInstall), null);
        divider(c2);
        item(c2, "", "上次更新", fmtTime2(lastUpdate), null);
        divider(c2);
        item(c2, "", "安装来源", installSrc, null);
        divider(c2);
        item(c2, "", "冻结状态", (isSuspended(pkg) ? "已冻结" : "未冻结")
                + (isHidden(pkg) ? " · 已隐藏" : ""), null);
    }

    private static String fmtTime2(long ms) {
        if (ms <= 0) return "—";
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
                .format(new java.util.Date(ms));
    }

    private void buildDetailComponents(LinearLayout parent, String pkg, float d) {
        parent.addView(sectionTitle("组件"));
        LinearLayout c = card(parent);
        StringBuilder sb = new StringBuilder();
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(pkg,
                    PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES
                            | PackageManager.GET_RECEIVERS | PackageManager.GET_PROVIDERS);
            int nA = 0, nS = 0, nR = 0, nP = 0;
            if (pi.activities != null) {
                nA = pi.activities.length;
                for (android.content.pm.ActivityInfo ai2 : pi.activities) sb.append("A ").append(ai2.name).append("\n");
            }
            if (pi.services != null) {
                nS = pi.services.length;
                for (android.content.pm.ServiceInfo si2 : pi.services) sb.append("S ").append(si2.name).append("\n");
            }
            if (pi.receivers != null) {
                nR = pi.receivers.length;
                for (android.content.pm.ActivityInfo ri : pi.receivers) sb.append("R ").append(ri.name).append("\n");
            }
            if (pi.providers != null) {
                nP = pi.providers.length;
                for (android.content.pm.ProviderInfo pr : pi.providers) sb.append("P ").append(pr.name).append("\n");
            }
            TextView tv = new TextView(this);
            tv.setTextSize(12);
            tv.setTextColor(Color.parseColor("#555555"));
            tv.setLineSpacing(0, 1.3f);
            tv.setPadding((int) (10 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
            tv.setText("Activity " + nA + " · Service " + nS + " · Receiver " + nR
                    + " · Provider " + nP + "\n" + sb);
            c.addView(tv);
        } catch (Throwable t) {
            TextView tv = new TextView(this);
            tv.setText("读取失败：" + shortMsg(t));
            c.addView(tv);
        }
    }

    private void buildDetailAppOps(LinearLayout parent, final String pkg, float d) {
        parent.addView(sectionTitle("AppOps"));
        LinearLayout c = card(parent);
        final TextView tv = new TextView(this);
        tv.setTextSize(11);
        tv.setTextColor(Color.parseColor("#555555"));
        tv.setLineSpacing(0, 1.3f);
        tv.setPadding((int) (10 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
        tv.setText("读取中…");
        c.addView(tv);
        new Thread(new Runnable() {
            @Override public void run() {
                final String out = runShell("appops get " + pkg);
                runOnUiThread(new Runnable() {
                    @Override public void run() { tv.setText(out); }
                });
            }
        }).start();
    }

    private void buildDetailData(LinearLayout parent, final String pkg, final String label, float d) {
        parent.addView(sectionTitle("应用数据"));
        LinearLayout c = card(parent);
        final TextView tv = new TextView(this);
        tv.setTextSize(11);
        tv.setTextColor(Color.parseColor("#555555"));
        tv.setLineSpacing(0, 1.3f);
        tv.setPadding((int) (10 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
        final String dataDir;
        String dd = "";
        try { dd = getPackageManager().getApplicationInfo(pkg, 0).dataDir; } catch (Throwable ignored) { }
        dataDir = dd;
        tv.setText(dataDir);
        c.addView(tv);
        divider(c);
        item(c, "", "计算占用", null, new View.OnClickListener() {
            @Override public void onClick(View v) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String out = runShell("du -sh " + dataDir + " 2>/dev/null");
                        runOnUiThread(new Runnable() {
                            @Override public void run() { tv.setText(dataDir + "\n" + out); }
                        });
                    }
                }).start();
            }
        });
        divider(c);
        item(c, "", "清除数据", null, new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("清除 " + label + " 的数据？")
                        .setMessage("pm clear " + pkg)
                        .setPositiveButton("清除", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface dlg, int w) {
                                shellAsync("pm clear " + pkg, "已清除");
                            }
                        })
                        .setNegativeButton("取消", null).show();
            }
        });
    }

    private void buildDetailBackup(LinearLayout parent, final String pkg, float d) {
        parent.addView(sectionTitle("备份恢复"));
        LinearLayout c = card(parent);
        item(c, "", "提取安装包", null, new View.OnClickListener() {
            @Override public void onClick(View v) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String out = extractApk(pkg);
                        runOnUiThread(new Runnable() {
                            @Override public void run() { toast(out); }
                        });
                    }
                }).start();
            }
        });
    }

    /** 提取 APK 到 Download：走 root/Shizuku 的 cp */
    private String extractApk(String pkg) {
        String apkPath = null;
        try { apkPath = getPackageManager().getApplicationInfo(pkg, 0).sourceDir; } catch (Throwable ignored) { }
        if (apkPath == null) return "找不到 APK 路径";
        String name = pkg + ".apk";
        String dst = "/sdcard/Download/" + name;
        String out = runShell("cp \"" + apkPath + "\" \"" + dst + "\" && chmod 644 \"" + dst + "\" && echo copied");
        return out.contains("copied") ? "已提取到 Download/" + name : "提取失败：" + out;
    }

    // ---------------- 运行时权限 ----------------

    private List<String[]> dangerousPerms(String pkg) {
        List<String[]> out = new ArrayList<>();
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            if (pi.requestedPermissions == null) return out;
            for (String p : pi.requestedPermissions) {
                if (!p.startsWith("android.permission.")) continue;
                try {
                    android.content.pm.PermissionInfo info =
                            getPackageManager().getPermissionInfo(p, 0);
                    if ((info.protectionLevel & android.content.pm.PermissionInfo.PROTECTION_DANGEROUS) == 0) {
                        continue;
                    }
                    String lbl = String.valueOf(info.loadLabel(getPackageManager()));
                    out.add(new String[]{p, lbl});
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 实际是否已授权（不是策略状态） */
    private boolean isPermGranted(String pkg, String perm) {
        try {
            return getPackageManager().checkPermission(perm, pkg)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private int grantState(String pkg, String perm) {
        try {
            return dpm.getPermissionGrantState(null, pkg, perm);
        } catch (Throwable t) {
            return -1;
        }
    }

    private void addPermissionSection(LinearLayout box, final String pkg, final String label, float d) {
        final List<String[]> perms = dangerousPerms(pkg);
        if (perms.isEmpty()) return;
        box.addView(sectionTitle("运行时权限"));
        LinearLayout c = card(box);
        for (int i = 0; i < perms.size(); i++) {
            final String perm = perms.get(i)[0];
            final String plabel = perms.get(i)[1];
            final int st = grantState(pkg, perm);
            final boolean granted = isPermGranted(pkg, perm);
            final TextView sv2 = new TextView(this);
            sv2.setTextSize(12);
            sv2.setText(granted ? "已允许" : (st == 2 ? "已撤销" : "未授予"));
            sv2.setTextColor(Color.parseColor(granted ? "#2E7D32" : (st == 2 ? "#C62828" : "#999999")));
            itemCustom(c, "\uD83D\uDD11", plabel, perm, sv2,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            setPerm(pkg, label, perm, plabel, !granted);
                        }
                    });
            if (i < perms.size() - 1) divider(c);
        }
        TextView note = new TextView(this);
        note.setText("点一下切换：已允许 → 撤销；未授予 → 恢复。权限随时可在系统设置里改回来，所以不要密码。");
        note.setTextSize(12);
        note.setTextColor(Color.parseColor("#999999"));
        note.setPadding(6, (int) (10 * d), 6, 0);
        note.setLineSpacing(0, 1.3f);
        box.addView(note);
    }

    private void setPerm(final String pkg, final String label, final String perm,
                         final String plabel, final boolean grant) {
        boolean done = false;
        boolean triedShell = false;
        // 有 root / Shizuku 时优先走 pm grant / pm revoke：
        // 设备所有者的 setPermissionGrantState 会把该包其它“默认授予”的权限重新授回（系统拉回来），shell 不会
        if (hasRoot() || shizukuGranted()) {
            triedShell = true;
            String out = runShell("pm " + (grant ? "grant" : "revoke") + " " + pkg + " " + perm);
            try { Thread.sleep(120); } catch (Throwable ignored) { }
            done = (isPermGranted(pkg, perm) == grant);
            log("shell " + (grant ? "grant " : "revoke ") + perm + " -> " + (done ? "ok" : "no-effect"));
        }
        if (!triedShell) {
            try {
                android.content.ComponentName admin = isDeviceOwner()
                        ? new android.content.ComponentName(this, SelfAdmin.class) : null;
                boolean r = dpm.setPermissionGrantState(admin, pkg, perm, grant
                        ? DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                        : DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED);
                done = r;
                if (!r) log("setPermissionGrantState=false " + perm);
            } catch (SecurityException se) {
                String msg = String.valueOf(se.getMessage());
                log("SEC: " + msg);
                if (msg.toLowerCase().contains("sensor")) {
                    toast("位置、相机、麦克风等传感器权限只能撤销，设备所有者不能授予；请到系统设置里开");
                } else {
                    toast("设备所有者无权修改该权限");
                }
            } catch (Throwable t) {
                toast("操作失败：" + shortMsg(t));
                log("权限操作失败：" + shortMsg(t));
            }
        }
        if (done) {
            toast((grant ? "已允许：" : "已撤销：") + plabel);
            log((grant ? "允许 " : "撤销 ") + perm);
        } else if (triedShell) {
            toast("系统不允许修改这个权限（可能被系统固定）");
            log("失败（系统固定）：" + perm);
        }
        refreshDetail(pkg, label, 1);
    }

    /** 详情页操作后刷新自己 */
    private void refreshDetail(final String pkg, final String label) {
        refreshDetail(pkg, label, 0);
    }

    private void refreshDetail(final String pkg, final String label, final int initTab) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                pushPage(label, buildAppDetailPage(pkg, label, initTab));
            }
        });
    }

    /** 解除类操作前要密码（没设密码就直接执行） */
    private void restorePassword(Runnable action) {
        requirePassword(action);
    }

    private void setSuspended(final String pkg, final String label, final boolean suspend) {
        try {
            dpm.setPackagesSuspended(null, new String[]{pkg}, suspend);
            log((suspend ? "冻结 " : "恢复 ") + label);
            toast((suspend ? "已冻结：" : "已恢复：") + label);
        } catch (Throwable t) {
            toast("操作失败：" + shortMsg(t));
            log("冻结失败：" + shortMsg(t));
        }
        buildList();
        refreshDetail(pkg, label);
    }

    private void setHidden(final String pkg, final String label, final boolean hide) {
        try {
            dpm.setApplicationHidden(null, pkg, hide);
            log((hide ? "隐藏 " : "恢复 ") + label);
            toast((hide ? "已隐藏：" : "已恢复：") + label);
        } catch (Throwable t) {
            toast("操作失败：" + shortMsg(t));
            log("隐藏失败：" + shortMsg(t));
        }
        buildList();
        refreshDetail(pkg, label);
    }

    // ---------------- 策略页 ----------------

    private SharedPreferences policyPrefs() {
        return getSharedPreferences("policy", MODE_PRIVATE);
    }

    /** 策略页（独立入口） */
    private View buildPolicyPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (14 * d);
        box.setPadding(pad, pad, pad, pad);
        sv.addView(box);
        addPolicySection(box);
        addInstallSection(box);
        return sv;
    }

    /** 策略开关：直接往给定容器里添 */
    private void addPolicySection(LinearLayout box) {
        float d = getResources().getDisplayMetrics().density;

        box.addView(sectionTitle("设备限制"));
        LinearLayout c1 = card(box);
        policyRow(c1, "\uD83D\uDCF7", "禁用相机", "整台设备上所有应用都不能调用相机", "p_camera");
        divider(c1);
        policyRow(c1, "\uD83D\uDDA5\uFE0F", "禁止截屏与录屏", "系统级禁止屏幕捉取（流媒体投屏也会受限）", "p_screen");
        divider(c1);
        policyRow(c1, "\uD83D\uDCF5", "禁用状态栏下拉", "防止从顶部拉下快捷开关（部分机型无效）", "p_status");

        box.addView(sectionTitle("用户限制"));
        LinearLayout c2 = card(box);
        policyRow(c2, "\uD83D\uDCE6", "禁止安装应用", "商店和侧载都装不了；你自己要装东西（包括升级本 App）得先关掉", "r_install");
        divider(c2);
        policyRow(c2, "\uD83D\uDD0C", "禁 USB 文件传输", "插电脑只能充电，不能传文件", "r_usb");
        divider(c2);
        policyRow(c2, "\u267B\uFE0F", "禁恢复出厂设置", "设置里的恢复出厂入口会被禁用", "r_factory");
        divider(c2);
        policyRow(c2, "\uD83D\uDC65", "禁止新增用户", "不能再开分身 / 新用户", "r_adduser");
        divider(c2);
        policyRow(c2, "\uD83D\uDC1E", "禁用调试功能", "关闭开发者选项里的调试能力", "r_debug");

        box.addView(sectionTitle("快捷动作"));
        box.addView(bigButton("立即锁屏", new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    dpm.lockNow();
                } catch (Throwable t) {
                    toast("失败：" + t.getClass().getSimpleName());
                }
            }
        }));
        box.addView(bigButton("重启设备", new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("重启设备？")
                        .setMessage("会立即重启，未保存的内容可能丢失。")
                        .setPositiveButton("重启", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface dlg, int w) {
                                try {
                                    dpm.reboot(null);
                                } catch (Throwable t) {
                                    toast("失败：" + t.getClass().getSimpleName());
                                }
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        }));

        TextView tip = new TextView(this);
        tip.setVisibility(View.GONE);
        tip.setText("");
        tip.setTextSize(12);
        tip.setTextColor(Color.parseColor("#999999"));
        tip.setPadding(6, (int) (14 * d), 6, 0);
        tip.setLineSpacing(0, 1.35f);
        box.addView(tip);
    }

    /** 一行开关：点一下切换，状态写在本地的 policy 配置里 */
    private void policyRow(LinearLayout card, String icon, String title, String sub, final String key) {
        final TextView st = new TextView(this);
        st.setTextSize(12);
        final boolean[] on = {policyPrefs().getBoolean(key, false)};
        st.setText(on[0] ? "已开启" : "已关闭");
        st.setTextColor(Color.parseColor(on[0] ? "#2E7D32" : "#999999"));
        final String t = title;
        itemCustom(card, icon, title, null, st, new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean next = !policyPrefs().getBoolean(key, false);
                try {
                    applyPolicy(key, next);
                    policyPrefs().edit().putBoolean(key, next).apply();
                    st.setText(next ? "已开启" : "已关闭");
                    st.setTextColor(Color.parseColor(next ? "#2E7D32" : "#999999"));
                    toast((next ? "已开启：" : "已关闭：") + t);
                } catch (Throwable ex) {
                    toast("失败：" + shortMsg(ex));
                }
            }
        });
    }

    private void applyPolicy(String key, boolean on) throws Throwable {
        switch (key) {
            case "p_camera":
                dpm.setCameraDisabled(adminComp(), on);
                break;
            case "p_screen":
                dpm.setScreenCaptureDisabled(adminComp(), on);
                break;
            case "p_status":
                dpm.setStatusBarDisabled(adminComp(), on);
                break;
            case "r_usb":
                restriction(android.os.UserManager.DISALLOW_USB_FILE_TRANSFER, on);
                break;
            case "r_factory":
                restriction(android.os.UserManager.DISALLOW_FACTORY_RESET, on);
                break;
            case "r_adduser":
                restriction(android.os.UserManager.DISALLOW_ADD_USER, on);
                break;
            case "r_debug":
                restriction(android.os.UserManager.DISALLOW_DEBUGGING_FEATURES, on);
                break;
            case "r_install":
                restriction(android.os.UserManager.DISALLOW_INSTALL_APPS, on);
                try {
                    restriction(android.os.UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, on);
                } catch (Throwable ignored) {
                }
                break;
        }
    }

    /** 自己是 DO 时传自己的管理组件；走 Dhizuku 委托时只能传 null */
    private ComponentName adminComp() {
        return isDeviceOwner() ? new ComponentName(this, SelfAdmin.class) : null;
    }

    private void restriction(String r, boolean on) {
        if (on) dpm.addUserRestriction(adminComp(), r);
        else dpm.clearUserRestriction(adminComp(), r);
    }

    // ---------------- 身份状态 ----------------

    private boolean isDeviceOwner() {
        try {
            return dpm != null && dpm.isDeviceOwnerApp(getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    private void refreshDeviceState() {
        if (status != null) {
            if (isDeviceOwner()) {
                status.setText("本工具就是设备所有者");
                status.setTextColor(Color.parseColor("#2E7D32"));
            } else if (hasDhizukuScopes()) {
                status.setText("已通过 Dhizuku 获得授权（委托模式）");
                status.setTextColor(Color.parseColor("#2E7D32"));
            } else {
                status.setText("还没有权限来源");
                status.setTextColor(Color.parseColor("#C62828"));
            }
        }
        if (tab == TAB_APP) buildList();
    }

    /** 当前是否拿到了 Dhizuku 的委托范围（委托模式可用） */
    private boolean hasDhizukuScopes() {
        try {
            if (!Dzh.init(this)) return false;
            String[] scopes = Dzh.getScopes(getPackageName());
            if (scopes == null) return false;
            for (String s : scopes) {
                if (SCOPE_PKG_ACCESS.equals(s)) return true;
                if (android.os.Build.VERSION.SDK_INT >= 35 && SCOPE_BLOCK_UNINSTALL.equals(s)) return true;
            }
        } catch (Throwable t) {
            return false;
        }
        return false;
    }

    // ---------------- Dhizuku 委托（非 DO 时的退路） ----------------

    private View buildDhizukuPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (14 * d);
        box.setPadding(pad, pad, pad, pad);
        sv.addView(box);

        box.addView(sectionTitle("Dhizuku 委托"));
        box.addView(lineTip("本工具不是设备所有者时，可以借 Dhizuku 的委托范围工作："
                + "能「禁止卸载」和「冻结/隐藏应用」。要全功能请走「设备所有者」。", d));

        box.addView(bigButton("① 检查连接", new View.OnClickListener() {
            @Override public void onClick(View v) { checkDhizuku(); }
        }));
        box.addView(bigButton("② 申请 Dhizuku 授权", new View.OnClickListener() {
            @Override public void onClick(View v) { requestPermissionNow(); }
        }));
        box.addView(bigButton("③ 申请委托范围", new View.OnClickListener() {
            @Override public void onClick(View v) { requestDelegation(); }
        }));
        box.addView(lineTip("步骤：先点 ②，在 Dhizuku 弹窗里点「允许」；再点 ③。\n"
                + "状态变成「委托模式」后，回「应用」页就能锁应用了。", d));

        return sv;
    }

    private TextView lineTip(String text, float d) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setTextColor(Color.parseColor("#888888"));
        t.setLineSpacing(0, 1.35f);
        t.setPadding(6, (int) (10 * d), 6, 0);
        return t;
    }

    private void checkDhizuku() {
        if (!Dzh.init(this)) {
            toast("没连上 Dhizuku：是否已安装并激活为设备所有者？");
            return;
        }
        try {
            String[] scopes = Dzh.getScopes(getPackageName());
            toast("当前委托：" + java.util.Arrays.toString(scopes));
        } catch (Throwable t) {
            toast("读取委托失败：" + t.getClass().getSimpleName());
        }
        refreshDeviceState();
    }

    private void requestPermissionNow() {
        try {
            android.os.Bundle bundle = new android.os.Bundle();
            bundle.putInt("uid", getApplicationInfo().uid);
            android.os.Binder listener = new android.os.Binder() {
                @Override protected boolean onTransact(int code, android.os.Parcel data,
                                                        android.os.Parcel reply, int flags) {
                    if (code == 1) {
                        data.enforceInterface("com.rosan.dhizuku.aidl.IDhizukuRequestPermissionListener");
                        final int r = data.readInt();
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                toast(r == 0 ? "授权已允许" : "授权被拒绝");
                                refreshDeviceState();
                            }
                        });
                        return true;
                    }
                    return false;
                }
            };
            bundle.putBinder("request_permission_binder", listener);
            Intent intent = new Intent("com.rosan.dhizuku.action.request.permission")
                    .setPackage("com.rosan.dhizuku")
                    .putExtras(bundle)
                    .putExtra("bundle", bundle)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            toast("打开授权页失败：" + t.getClass().getSimpleName());
        }
    }

    private void requestDelegation() {
        try {
            String[] cur = Dzh.getScopes(getPackageName());
            java.util.List<String> next = new java.util.ArrayList<>();
            if (cur != null) {
                for (String s : cur) next.add(s);
            }
            if (!next.contains(SCOPE_PKG_ACCESS)) next.add(SCOPE_PKG_ACCESS);
            if (!next.contains(SCOPE_PERMISSION_GRANT)) next.add(SCOPE_PERMISSION_GRANT);
            if (android.os.Build.VERSION.SDK_INT >= 35
                    && !next.contains(SCOPE_BLOCK_UNINSTALL)) {
                next.add(SCOPE_BLOCK_UNINSTALL);
            }
            Dzh.setScopes(getPackageName(), next.toArray(new String[0]));
            toast("委托已提交：" + next);
        } catch (Throwable t) {
            toast("提交失败：" + t.getClass().getSimpleName());
        }
        refreshDeviceState();
    }

    /** 设备所有者页：状态、接管、释放、Shizuku 自检 */
    private View buildOwnerPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F7F8FA"));
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (14 * d);
        box.setPadding(pad, pad, pad, pad);
        sv.addView(box);

        box.addView(sectionTitle("状态"));
        LinearLayout c1 = card(box);
        item(c1, "\uD83D\uDC51", "当前身份",
                isDeviceOwner() ? "本工具就是设备所有者" : "还不是设备所有者", null);
        divider(c1);
        item(c1, "\uD83E\uDDF1", "管理组件", SelfAdmin.class.getName(), null);

        if (isDeviceOwner()) {
            box.addView(sectionTitle("释放"));
            box.addView(bigButton("释放设备所有者（需密码）", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    requirePassword(new Runnable() {
                        @Override public void run() { confirmRelease(); }
                    });
                }
            }));
            TextView tip = new TextView(this);
            tip.setText("释放后本工具变回普通 app：所有「禁止卸载」失效，之后可以正常卸载它。");
            tip.setTextSize(12);
            tip.setTextColor(Color.parseColor("#999999"));
            tip.setPadding(6, 8, 6, 0);
            box.addView(tip);
        }

        // 激活方式：始终可见，已是 DO 时当备用说明
        box.addView(sectionTitle("激活方式"));
        if (isDeviceOwner()) {
            TextView already = new TextView(this);
            already.setVisibility(View.GONE);
            box.addView(already);
        }
        box.addView(bigButton("① 通过 Shizuku 接管（免 root，推荐）", new View.OnClickListener() {
            @Override public void onClick(View v) {
                requirePassword(new Runnable() {
                    @Override public void run() { shizukuTakeover(); }
                });
            }
        }));
        box.addView(bigButton("② 用本机 root 一键接管", new View.OnClickListener() {
            @Override public void onClick(View v) {
                requirePassword(new Runnable() {
                    @Override public void run() { confirmTakeover(); }
                });
            }
        }));
        box.addView(bigButton("③ 复制 adb 命令（电脑上执行）", new View.OnClickListener() {
            @Override public void onClick(View v) { copyAdbCommand(); }
        }));
        TextView tip2 = new TextView(this);
        tip2.setText("前提：无其他设备所有者、无次要用户、未登录账号、系统未配置。任一不满足，系统会直接拒绝并给出原因。\n"
                + "Shizuku 路线需先在本页下方完成授权。");
        tip2.setTextSize(12);
        tip2.setTextColor(Color.parseColor("#999999"));
        tip2.setPadding(6, 8, 6, 0);
        tip2.setLineSpacing(0, 1.3f);
        box.addView(tip2);

        box.addView(sectionTitle("Shizuku"));
        LinearLayout c2 = card(box);
        item(c2, "\uD83D\uDD27", "状态", shizukuState(), null);
        box.addView(bigButton("获取 Shizuku 授权", new View.OnClickListener() {
            @Override public void onClick(View v) { requestShizuku(); }
        }));
        box.addView(bigButton("跑一次 id 自检", new View.OnClickListener() {
            @Override public void onClick(View v) { shizukuTest(); }
        }));
        TextView st = new TextView(this);
        st.setText("自检只是在 Shizuku 里执行一条 shell 命令（id），不会改任何设置。");
        st.setTextSize(12);
        st.setTextColor(Color.parseColor("#999999"));
        st.setPadding(6, 8, 6, 0);
        box.addView(st);

        // 策略开关直接嵌在这一页
        return sv;
    }

    private String shizukuState() {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) return "未运行";
            return rikka.shizuku.Shizuku.checkSelfPermission()
                    == android.content.pm.PackageManager.PERMISSION_GRANTED
                    ? "运行中，已授权" : "运行中，未授权";
        } catch (Throwable t) {
            return "不可用：" + t.getClass().getSimpleName();
        }
    }

    private boolean shizukuGranted() {
        try {
            return rikka.shizuku.Shizuku.pingBinder()
                    && rikka.shizuku.Shizuku.checkSelfPermission()
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 请求 Shizuku 授权（弹窗里点允许） */
    private void requestShizuku() {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) {
                toast("Shizuku 没在运行：先打开 Shizuku 启动服务");
                return;
            }
            if (rikka.shizuku.Shizuku.checkSelfPermission()
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                toast("已经授权过了");
                return;
            }
            rikka.shizuku.Shizuku.requestPermission(REQ_SHIZUKU);
            toast("已发起请求，在 Shizuku 弹窗里点「允许」");
        } catch (Throwable t) {
            toast("请求失败：" + t.getClass().getSimpleName());
        }
    }

    private void shizukuTest() {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) { toast("Shizuku 没在运行"); return; }
            if (rikka.shizuku.Shizuku.checkSelfPermission()
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                rikka.shizuku.Shizuku.requestPermission(REQ_SHIZUKU);
                toast("已请求授权，允许后再点一次");
                return;
            }
        } catch (Throwable t) {
            toast("Shizuku 调用失败：" + t.getClass().getSimpleName());
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                String out;
                try {
                    java.lang.reflect.Method m = rikka.shizuku.Shizuku.class.getDeclaredMethod(
                            "newProcess", String[].class, String[].class, String.class);
                    m.setAccessible(true);
                    Object proc = m.invoke(null,
                            (Object) new String[]{"sh", "-c", "id; getprop ro.build.version.sdk"}, null, null);
                    rikka.shizuku.ShizukuRemoteProcess p = (rikka.shizuku.ShizukuRemoteProcess) proc;
                    out = readAll(p.getInputStream()) + readAll(p.getErrorStream());
                    out = "exit=" + p.waitFor() + "\n" + out.trim();
                } catch (Throwable t) {
                    out = t.toString();
                }
                final String msg = out;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Shizuku 自检结果")
                                .setMessage(msg)
                                .setPositiveButton("知道了", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    /** 释放设备所有者（需先过密码） */
    private void confirmRelease() {
        new AlertDialog.Builder(this)
                .setTitle("释放设备所有者？")
                .setMessage("本工具会变回普通 app，所有「禁止卸载」保护失效。\n除非你确定要卸载它，否则不要这么做。")
                .setPositiveButton("仍然释放", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int w) {
                        try {
                            dpm.clearDeviceOwnerApp(getPackageName());
                            toast("已释放");
                        } catch (Throwable t) {
                            toast("失败：" + t.getClass().getSimpleName());
                        }
                        refreshDeviceState();
                        popPage();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 接管设备所有者 ----------------

    private void copyAdbCommand() {
        try {
            String cmd = "adb shell dpm set-device-owner " + getPackageName()
                    + "/" + SelfAdmin.class.getName();
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("cmd", cmd));
            toast("已复制，去电脑上粘贴执行");
        } catch (Throwable t) {
            toast("复制失败：" + t.getClass().getSimpleName());
        }
    }

    private void confirmTakeover() {
        new AlertDialog.Builder(this)
                .setTitle("用 root 接管设备所有者？")
                .setMessage("会依次执行：\n"
                        + "1. 把系统标记为“未配置”\n"
                        + "2. dpm set-device-owner " + getPackageName() + "\n"
                        + "3. 恢复“已配置”标记\n\n"
                        + "前提：无其他 DO、无次要用户、无登录账号。任一不满足会被系统拒绝并给出原因。")
                .setPositiveButton("执行", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int w) { takeover(); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void takeover() {
        final String cmd = "settings put global device_provisioned 0; "
                + "settings put secure user_setup_complete 0; "
                + "dpm set-device-owner " + getPackageName() + "/" + SelfAdmin.class.getName() + "; "
                + "settings put global device_provisioned 1; "
                + "settings put secure user_setup_complete 1";
        log("开始接管…");
        new Thread(new Runnable() {
            @Override public void run() {
                String out = "";
                int rc = -1;
                try {
                    Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/su", "-c", cmd});
                    out = readAll(p.getErrorStream()) + readAll(p.getInputStream());
                    rc = p.waitFor();
                } catch (Throwable t) {
                    out = t.toString();
                }
                final String msg = out.trim();
                final int code = rc;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        log("exit=" + code + "\n" + msg);
                        refreshDeviceState();
                        if (isDeviceOwner()) toast("接管成功，本工具现在是设备所有者");
                        else toast("接管失败，日志里有原因");
                    }
                });
            }
        }).start();
    }

    private static final int REQ_SHIZUKU = 4101;

    /** 通过 Shizuku（借 shell 身份）执行 dpm set-device-owner */
    private void shizukuTakeover() {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) {
                toast("Shizuku 没在运行：先打开 Shizuku 并把服务启动起来");
                return;
            }
            if (rikka.shizuku.Shizuku.checkSelfPermission()
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                rikka.shizuku.Shizuku.requestPermission(REQ_SHIZUKU);
                toast("在 Shizuku 弹窗里点「允许」，回来再点一次");
                return;
            }
        } catch (Throwable t) {
            log("Shizuku 不可用：" + t);
            toast("Shizuku 不可用：" + t.getClass().getSimpleName());
            return;
        }
        final String cmd = "settings put global device_provisioned 0; "
                + "settings put secure user_setup_complete 0; "
                + "dpm set-device-owner " + getPackageName() + "/" + SelfAdmin.class.getName() + "; "
                + "settings put global device_provisioned 1; "
                + "settings put secure user_setup_complete 1";
        log("通过 Shizuku 执行接管…");
        new Thread(new Runnable() {
            @Override public void run() {
                String out = "";
                int rc = -1;
                try {
                    // Shizuku.newProcess 在 13.x 里是 private，只能反射调
                    java.lang.reflect.Method m = rikka.shizuku.Shizuku.class.getDeclaredMethod(
                            "newProcess", String[].class, String[].class, String.class);
                    m.setAccessible(true);
                    Object proc = m.invoke(null, (Object) new String[]{"sh", "-c", cmd}, null, null);
                    rikka.shizuku.ShizukuRemoteProcess p = (rikka.shizuku.ShizukuRemoteProcess) proc;
                    out = readAll(p.getErrorStream()) + readAll(p.getInputStream());
                    rc = p.waitFor();
                } catch (Throwable t) {
                    out = t.toString();
                }
                final String msg = out.trim();
                final int code = rc;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        log("exit=" + code + "\n" + msg);
                        refreshDeviceState();
                        if (isDeviceOwner()) toast("接管成功，本工具现在是设备所有者");
                        else toast("接管失败，下方日志里有原因");
                    }
                });
            }
        }).start();
    }

    private static String readAll(java.io.InputStream in) {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in));
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
            r.close();
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private void confirmLockAll() {
        final int n;
        synchronized (apps) { n = apps.size(); }
        new AlertDialog.Builder(this)
                .setTitle("全部锁定")
                .setMessage("将把列表中全部 " + n + " 个应用设为「禁止卸载」。\n"
                        + "这会包括你平时不会锁的应用，确定吗？")
                .setPositiveButton("确定锁定", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        bulkSet(true);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void bulkSet(boolean block) {
        List<String> all = new ArrayList<>();
        synchronized (apps) {
            for (String[] a : apps) all.add(a[0]);
        }
        int ok = 0, fail = 0;
        for (String p : all) {
            try {
                dpm.setUninstallBlocked(null, p, block);
                ok++;
            } catch (Throwable t) {
                fail++;
            }
        }
        log((block ? "全部锁定" : "全部解锁") + "：成功 " + ok + "，失败 " + fail);
        buildList();
    }

    private void confirmUnlockAll() {
        requirePassword(new Runnable() {
            @Override public void run() { doConfirmUnlockAll(); }
        });
    }

    private void doConfirmUnlockAll() {
        new AlertDialog.Builder(this)
                .setTitle("全部解锁")
                .setMessage("会把列表中所有应用的「禁止卸载」解除。\n确定吗？")
                .setPositiveButton("确定", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        unlockAll();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void unlockAll() {
        List<String> all = new ArrayList<>();
        synchronized (apps) {
            for (String[] a : apps) all.add(a[0]);
        }
        int ok = 0, fail = 0;
        for (String p : all) {
            try {
                dpm.setUninstallBlocked(null, p, false);
                ok++;
            } catch (Throwable t) {
                fail++;
            }
        }
        log("全部解锁：成功 " + ok + "，失败 " + fail);
        buildList();
    }

    private void applyTo(List<String> targets, boolean block) {
        if (targets.isEmpty()) {
            Toast.makeText(this, "先勾选应用", Toast.LENGTH_SHORT).show();
            return;
        }
        int ok = 0, fail = 0;
        for (String p : targets) {
            try {
                dpm.setUninstallBlocked(null, p, block);
                ok++;
            } catch (Throwable t) {
                fail++;
                Log.e(TAG, "失败 " + p, t);
            }
        }
        log((block ? "锁定" : "解锁") + "完成：成功 " + ok + "，失败 " + fail);
        buildList();
    }

    private boolean isLocked(String pkg) {
        try {
            return dpm.isUninstallBlocked(null, pkg);
        } catch (Throwable t) {
            return false;
        }
    }

    private String shortMsg(Throwable t) {
        String m = t.getMessage();
        if (m == null) return t.getClass().getSimpleName();
        int i = m.indexOf(':');
        return t.getClass().getSimpleName() + (i > 0 ? m.substring(i) : "");
    }

    private void log(String s) {
        Log.i(TAG, s);
        if (logView != null) logView.setText(s);
    }

    // ==================== 安全排查（2.1.0） ====================

    private LinearLayout inspectHost;
    private TextView inspectSummary;
    private Boolean rootCache = null;

    /** 单个应用身上的"管控痕迹" */
    private static class Flag {
        String pkg;
        String label;
        boolean deviceOwner, profileOwner, admin, a11y, notif, usage, overlay;
        final List<String> adminCls = new ArrayList<String>();
    }

    private View buildInspectPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F2F3F5"));
        int pad = (int) (14 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        sv.addView(box);

        box.addView(sectionTitle("总览"));
        LinearLayout c = card(box);
        inspectSummary = new TextView(this);
        inspectSummary.setTextSize(13);
        inspectSummary.setTextColor(Color.parseColor("#333333"));
        inspectSummary.setLineSpacing(0, 1.4f);
        inspectSummary.setText("正在扫描…");
        c.addView(inspectSummary);

        box.addView(bigButton("重新扫描", new View.OnClickListener() {
            @Override public void onClick(View v) { inspectScan(); }
        }));
        box.addView(bigButton("清空所有无障碍服务", new View.OnClickListener() {
            @Override public void onClick(View v) {
                requirePassword(new Runnable() {
                    @Override public void run() { confirmClearA11y(); }
                });
            }
        }));

        inspectHost = new LinearLayout(this);
        inspectHost.setOrientation(LinearLayout.VERTICAL);
        box.addView(inspectHost);

        inspectScan();
        return sv;
    }

    private void inspectScan() {
        if (inspectHost == null || inspectSummary == null) return;
        inspectSummary.setText("正在扫描（读取系统权限状态）…");
        inspectHost.removeAllViews();
        new Thread(new Runnable() {
            @Override public void run() {
                final Map<String, Flag> map = collectFlags();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        renderInspect(map);
                    }
                });
            }
        }).start();
    }

    private Flag flagOf(Map<String, Flag> map, String pkg) {
        if (pkg == null || pkg.length() == 0) pkg = "?";
        Flag f = map.get(pkg);
        if (f == null) {
            f = new Flag();
            f.pkg = pkg;
            map.put(pkg, f);
        }
        return f;
    }

    private Map<String, Flag> collectFlags() {
        Map<String, Flag> map = new java.util.LinkedHashMap<String, Flag>();
        PackageManager pm = getPackageManager();

        // 设备管理员 / DO / PO
        try {
            List<ComponentName> admins = dpm.getActiveAdmins();
            if (admins != null) {
                for (ComponentName cn : admins) {
                    Flag f = flagOf(map, cn.getPackageName());
                    f.admin = true;
                    f.adminCls.add(cn.getClassName());
                    try {
                        if (dpm.isDeviceOwnerApp(cn.getPackageName())) f.deviceOwner = true;
                        if (dpm.isProfileOwnerApp(cn.getPackageName())) f.profileOwner = true;
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "读管理员失败", t);
        }

        // 无障碍
        try {
            android.view.accessibility.AccessibilityManager am =
                    (android.view.accessibility.AccessibilityManager)
                            getSystemService(ACCESSIBILITY_SERVICE);
            List<android.accessibilityservice.AccessibilityServiceInfo> list =
                    am.getEnabledAccessibilityServiceList(
                            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            if (list != null) {
                for (android.accessibilityservice.AccessibilityServiceInfo info : list) {
                    if (info.getResolveInfo() == null || info.getResolveInfo().serviceInfo == null) continue;
                    flagOf(map, info.getResolveInfo().serviceInfo.packageName).a11y = true;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "读无障碍失败", t);
        }

        // 通知使用权
        try {
            String s = android.provider.Settings.Secure.getString(
                    getContentResolver(), "enabled_notification_listeners");
            if (s != null) {
                for (String part : s.split(":")) {
                    part = part.trim();
                    if (part.length() == 0) continue;
                    int i = part.indexOf('/');
                    flagOf(map, i > 0 ? part.substring(0, i) : part).notif = true;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "读通知使用权失败", t);
        }

        // 使用情况访问 / 悬浮窗：要 shell（root 或 Shizuku）
        try {
            for (String l : runShell("appops query-op GET_USAGE_STATS allow").split("\n")) {
                l = l.trim();
                if (isPkgName(l)) flagOf(map, l).usage = true;
            }
            for (String l : runShell("appops query-op SYSTEM_ALERT_WINDOW allow").split("\n")) {
                l = l.trim();
                if (isPkgName(l)) flagOf(map, l).overlay = true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "读 appops 失败", t);
        }

        // 应用名
        for (Flag f : map.values()) {
            try {
                ApplicationInfo ai = pm.getApplicationInfo(f.pkg, 0);
                f.label = pm.getApplicationLabel(ai).toString();
            } catch (Throwable t) {
                f.label = f.pkg;
            }
        }
        // 本机 Owner Toolbox 自己就是设备所有者，不当作“外部管控”列出来
        map.remove(getPackageName());
        return map;
    }

    private static boolean isPkgName(String s) {
        if (s.length() < 3 || s.length() > 120) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_';
            if (!ok) return false;
        }
        return true;
    }

    private int riskOf(Flag f) {
        int hits = 0;
        if (f.admin) hits++;
        if (f.a11y) hits++;
        if (f.usage) hits++;
        if (f.overlay) hits++;
        if (f.notif) hits++;
        boolean red = (f.admin && f.a11y) || (f.a11y && f.usage) || (f.admin && f.usage);
        if (red) return 2;
        if (hits >= 2) return 1;
        return 0;
    }

    private void renderInspect(Map<String, Flag> map) {
        int nAdmin = 0, nA11y = 0, nRed = 0, nYellow = 0;
        for (Flag f : map.values()) {
            if (f.admin) nAdmin++;
            if (f.a11y) nA11y++;
            int r = riskOf(f);
            if (r == 2) nRed++;
            else if (r == 1) nYellow++;
        }
        String shell = hasRoot() ? "root" : (shizukuGranted() ? "Shizuku" : "无（只能看，不能改）");
        inspectSummary.setText("设备管理员：" + nAdmin + " 个\n"
                + "已开启的无障碍：" + nA11y + " 个\n"
                + "疑似管控（红）：" + nRed + " 个　可疑（黄）：" + nYellow + " 个\n"
                + "执行通道：" + shell + "\n"
                + "（本机 Owner Toolbox 自己是设备所有者，不在此列表）");

        inspectHost.removeAllViews();
        if (map.isEmpty()) {
            inspectHost.addView(sectionTitle("没有发现任何管控痕迹"));
            return;
        }

        List<Flag> list = new ArrayList<Flag>(map.values());
        Collections.sort(list, new Comparator<Flag>() {
            @Override public int compare(Flag a, Flag b) {
                int ra = riskOf(a), rb = riskOf(b);
                if (ra != rb) return rb - ra;
                return a.label.compareToIgnoreCase(b.label);
            }
        });

        inspectHost.addView(sectionTitle("逐项检查"));
        for (final Flag f : list) {
            addFlagCard(inspectHost, f);
        }
        addSystemComponentsSection(inspectHost);
    }

    /** 系统组件（运营商 DM / 遥测）状态：0=未安装 1=已卸载(用户0) 2=已停用 3=正常 */
    private int componentState(String pkg) {
        PackageManager pm = getPackageManager();
        try {
            pm.getApplicationInfo(pkg, 0);
            int setting = pm.getApplicationEnabledSetting(pkg);
            boolean enabled = setting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    && setting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    && setting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED;
            return enabled ? 3 : 2;
        } catch (Throwable ignored) { }
        try {
            pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES);
            return 1;
        } catch (Throwable ignored) { }
        return 0;
    }

    private void addSystemComponentsSection(LinearLayout host) {
        final String[][] comps = {
                {"com.vivo.devicereg", "运营商 DM（移动/电信）"},
                {"com.mobiletools.systemhelper", "运营商 DM（联通）"},
                {"com.vivo.networkimprove", "NetworkImprove"},
                {"com.bbk.iqoo.logsystem", "日志系统"},
                {"com.vivo.nps", "NPS"},
                {"com.vivo.epm", "EPM"},
                {"com.qti.qcc", "QCC"},
                {"com.qualcomm.qti.devicestatisticsservice", "设备统计"},
        };
        PackageManager pm = getPackageManager();
        for (int i = 0; i < comps.length; i++) {
            final String pkg = comps[i][0];
            final String role = comps[i][1];
            final int state = componentState(pkg);
            if (state == 0) continue;
            String label = pkg;
            try {
                label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
            } catch (Throwable ignored) { }
            final String flabel = label;
            String st = state == 3 ? "正常" : (state == 2 ? "已停用" : "已卸载");
            LinearLayout c = card(host);
            TextView head = new TextView(this);
            head.setTextSize(15);
            head.setTextColor(Color.parseColor(state == 3 ? "#1A1A1A"
                    : (state == 2 ? "#EF6C00" : "#999999")));
            head.setText(label);
            head.setPadding(0, 0, 0, (int) (4 * getResources().getDisplayMetrics().density));
            c.addView(head);
            TextView sub = new TextView(this);
            sub.setTextSize(11);
            sub.setTextColor(Color.parseColor("#888888"));
            sub.setLineSpacing(0, 1.3f);
            sub.setText(pkg + "\n痕迹：" + role + " · " + st);
            c.addView(sub);
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    pushPage(flabel, buildAppDetailPage(pkg, flabel));
                }
            });
        }
    }

    /** 权限分级：0=危险 1=签名 2=普通 3=未知 */
    private int permRank(String name, PackageManager pm) {
        try {
            android.content.pm.PermissionInfo pi = pm.getPermissionInfo(name, 0);
            int base = pi.protectionLevel & android.content.pm.PermissionInfo.PROTECTION_MASK_BASE;
            if (base == android.content.pm.PermissionInfo.PROTECTION_DANGEROUS) return 0;
            if (base == android.content.pm.PermissionInfo.PROTECTION_SIGNATURE
                    || base == android.content.pm.PermissionInfo.PROTECTION_SIGNATURE_OR_SYSTEM) return 1;
            return 2;
        } catch (Throwable t) {
            return 3;
        }
    }

    /** 把组件索取的权限按 危险 > 签名 > 普通 排序成多行文字 */
    private String buildPermText(String pkg, PackageManager pm) {
        String[] perms;
        try {
            android.content.pm.PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            perms = pi.requestedPermissions;
        } catch (Throwable t) {
            return "";
        }
        if (perms == null || perms.length == 0) return "";
        final String[] names = new String[perms.length];
        final int[] ranks = new int[perms.length];
        int[] counts = new int[4];
        for (int i = 0; i < perms.length; i++) {
            names[i] = perms[i];
            ranks[i] = permRank(perms[i], pm);
            counts[ranks[i]]++;
        }
        Integer[] idx = new Integer[perms.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        java.util.Arrays.sort(idx, new java.util.Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                if (ranks[a] != ranks[b]) return ranks[a] - ranks[b];
                return names[a].compareToIgnoreCase(names[b]);
            }
        });
        String[] cat = {"危险", "签名", "普通", "未知"};
        StringBuilder sb = new StringBuilder("权限（" + perms.length + "）：危险 " + counts[0]
                + " · 签名 " + counts[1] + " · 普通 " + counts[2]);
        if (counts[3] > 0) sb.append(" · 未知 ").append(counts[3]);
        for (int i = 0; i < idx.length; i++) {
            int k = idx[i];
            String pn = names[k];
            if (pn.startsWith("android.permission.")) pn = pn.substring("android.permission.".length());
            sb.append("\n[").append(cat[ranks[k]]).append("] ").append(pn);
        }
        return sb.toString();
    }

    private void confirmSysComp(String title, final String cmd, final String doneMsg) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(cmd)
                .setPositiveButton("执行", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int w) {
                        shellAsync(cmd, doneMsg);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void addFlagCard(LinearLayout host, final Flag f) {
        int risk = riskOf(f);
        LinearLayout c = card(host);

        TextView head = new TextView(this);
        head.setTextSize(15);
        head.setTextColor(Color.parseColor(risk == 2 ? "#C62828" : (risk == 1 ? "#EF6C00" : "#1A1A1A")));
        head.setText((risk == 2 ? "⛔ " : (risk == 1 ? "⚠️ " : "")) + f.label);
        head.setPadding(0, 0, 0, (int) (4 * getResources().getDisplayMetrics().density));
        c.addView(head);

        StringBuilder sb = new StringBuilder(f.pkg);
        sb.append("\n痕迹：");
        if (f.deviceOwner) sb.append("设备所有者 ");
        if (f.profileOwner) sb.append("配置文件所有者 ");
        if (f.admin) sb.append("设备管理员 ");
        if (f.a11y) sb.append("无障碍 ");
        if (f.usage) sb.append("使用情况访问 ");
        if (f.overlay) sb.append("悬浮窗 ");
        if (f.notif) sb.append("通知使用权 ");
        TextView sub = new TextView(this);
        sub.setTextSize(11);
        sub.setTextColor(Color.parseColor("#888888"));
        sub.setLineSpacing(0, 1.3f);
        sub.setText(sb.toString());
        c.addView(sub);

        if (f.admin) {
            divider(c);
            item(c, "🗝️", "撤销设备管理员", f.deviceOwner
                            ? "它是设备所有者，只能转移所有权，不能直接撤"
                            : "走 dpm remove-active-admin（仅 testOnly 应用可撤）",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            requirePassword(new Runnable() {
                                @Override public void run() { revokeAdmin(f); }
                            });
                        }
                    });

            if (hasRoot()) {
                divider(c);
                item(c, "💥", "强制移除（root）", "管理员挡着卸不掉时用这条：删 APK + 数据，需重启", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        requirePassword(new Runnable() {
                            @Override public void run() { confirmForceRemove(f); }
                        });
                    }
                });
            }
        }
    }

    private void revokeAdmin(final Flag f) {
        if (f.deviceOwner) {
            new AlertDialog.Builder(this)
                    .setTitle("它是设备所有者")
                    .setMessage("设备所有者不能这样撤掉。\n要么把所有权转移给别的管理组件，要么恢复出厂。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        final StringBuilder cmds = new StringBuilder();
        for (String cls : f.adminCls) {
            cmds.append("dpm remove-active-admin ").append(f.pkg).append('/').append(cls).append("; ");
        }
        new AlertDialog.Builder(this)
                .setTitle("撤销管理员：" + f.label)
                .setMessage("将执行：\n" + cmds.toString().replace("; ", "\n")
                        + "\nAndroid 只允许撤销声明了 testOnly 的管理员；如果不是，会返回错误，"
                        + "那就用「强制移除（root）」这一条。")
                .setPositiveButton("执行", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int w) {
                        shellAsync(cmds.toString(), "撤销结果见日志");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmForceRemove(final Flag f) {
        final EditText confirm = new EditText(this);
        confirm.setHint("输入「删除」两个字");
        confirm.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("强制移除 " + f.label + "？")
                .setMessage("会用 root 直接删掉：\n"
                        + "• 应用安装目录（/data/app/…）\n"
                        + "• 数据目录（/data/data/" + f.pkg + "）\n\n"
                        + "绕过「管理员不许卸载」的限制。完成后需要重启一次，系统才会彻底忘掉它。\n\n"
                        + "这是不可撤销的操作，请输入「删除」确认。")
                .setView(confirm)
                .setPositiveButton("删掉并重启", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int w) {
                        if (!"删除".equals(confirm.getText().toString().trim())) {
                            toast("确认词不对，已取消");
                            return;
                        }
                        String cmd = "P=$(pm path " + f.pkg + " | head -1 | sed 's/^package://'); "
                                + "if [ -n \"$P\" ]; then rm -rf \"$(dirname \"$(dirname \"$P\")\")\"; fi; "
                                + "rm -rf /data/data/" + f.pkg + "; "
                                + "rm -f /data/user/0/" + f.pkg + "; echo removed";
                        String out = runShell(cmd);
                        log("强制移除 " + f.pkg + "\n" + out);
                        toast(out.contains("removed") ? "已删除，重启后彻底消失" : "执行结果见日志");
                        inspectScan();
                    }
                })
                .setNegativeButton("再想想", null)
                .show();
    }

    private void confirmClearA11y() {
        new AlertDialog.Builder(this)
                .setTitle("清空所有无障碍服务？")
                .setMessage("会执行：\nsettings put secure enabled_accessibility_services ''\n"
                        + "settings put secure accessibility_enabled 0\n\n"
                        + "影响：所有依赖无障碍的 App 立刻失效（包括我们自己的「眼睛」，"
                        + "需要用的时候在 Termux 里跑 eyes-on.sh 恢复）。")
                .setPositiveButton("清空", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dlg, int w) {
                        shellAsync("settings put secure enabled_accessibility_services ''; "
                                + "settings put secure accessibility_enabled 0; echo a11y-cleared", "无障碍已清空");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private boolean hasRoot() {
        if (rootCache == null) {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/su", "-c", "id -u"});
                String out = readAll(p.getInputStream());
                p.waitFor();
                rootCache = out.trim().startsWith("0");
            } catch (Throwable t) {
                rootCache = false;
            }
        }
        return rootCache.booleanValue();
    }

    /** 同步执行：优先 root，其次 Shizuku，都没有就返回提示 */
    private String runShell(String cmd) {
        if (hasRoot()) {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/su", "-c", cmd});
                String out = readAll(p.getInputStream()) + readAll(p.getErrorStream());
                int rc = p.waitFor();
                return "exit=" + rc + "\n" + out.trim();
            } catch (Throwable t) {
                return "ERR " + t;
            }
        }
        if (shizukuGranted()) {
            try {
                java.lang.reflect.Method m = rikka.shizuku.Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                m.setAccessible(true);
                Object proc = m.invoke(null, (Object) new String[]{"sh", "-c", cmd}, null, null);
                rikka.shizuku.ShizukuRemoteProcess p = (rikka.shizuku.ShizukuRemoteProcess) proc;
                String out = readAll(p.getInputStream()) + readAll(p.getErrorStream());
                int rc = p.waitFor();
                return "exit=" + rc + "\n" + out.trim();
            } catch (Throwable t) {
                return "ERR " + t;
            }
        }
        return "无 root / Shizuku 通道，无法执行";
    }

    private void shellAsync(final String cmd, final String doneMsg) {
        new Thread(new Runnable() {
            @Override public void run() {
                final String out = runShell(cmd);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        log(cmd + "\n" + out);
                        toast(out.contains("exit=0") ? doneMsg : "结果见日志");
                        inspectScan();
                    }
                });
            }
        }).start();
    }
}
