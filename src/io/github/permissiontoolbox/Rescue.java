package io.github.permissiontoolbox;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.pm.ApplicationInfo;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

/**
 * 自救面板。
 *
 * <p>存在的意义：主界面出问题时（崩溃、更新装坏、被改），系统里那些"禁止卸载"的策略
 * 仍然生效，但用户没有入口去解开。本页面只做一件事——把所有已锁定的包解开。
 *
 * <p>两个刻意的设计：
 * <ul>
 *   <li>exported=false：普通 App 无法拉起，只能由 root shell 唤起
 *       {@code su -c 'am start -n io.github.permissiontoolbox/.Rescue'}</li>
 *   <li>android:process=":rescue"：独立进程，不加载主界面那套 100KB 的代码，
 *       主界面崩溃时它仍然能用</li>
 * </ul>
 */
public class Rescue extends Activity {

    private DevicePolicyManager dpm;
    private final ArrayList<String> locked = new ArrayList<String>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);

        boolean isOwner = false;
        try {
            isOwner = dpm != null && dpm.isDeviceOwnerApp(getPackageName());
        } catch (Throwable ignored) {
        }

        if (dpm != null) {
            try {
                for (ApplicationInfo ai : getPackageManager().getInstalledApplications(0)) {
                    try {
                        if (dpm.isUninstallBlocked(null, ai.packageName)) {
                            locked.add(ai.packageName);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        int pad = (int) (16 * getResources().getDisplayMetrics().density);

        ScrollView sv = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(pad, pad * 2, pad, pad * 2);
        ll.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("自救面板");
        title.setTextSize(20);
        ll.addView(title);

        TextView info = new TextView(this);
        StringBuilder sb = new StringBuilder();
        sb.append("设备所有者：").append(isOwner ? "正常" : "已丢失（当前无法解锁）").append("\n");
        sb.append("已锁定应用：").append(locked.size()).append(" 个\n");
        if (!locked.isEmpty()) {
            sb.append("\n");
            for (int i = 0; i < locked.size() && i < 40; i++) {
                sb.append("· ").append(locked.get(i)).append("\n");
            }
            if (locked.size() > 40) {
                sb.append("… 其余 ").append(locked.size() - 40).append(" 个略\n");
            }
        }
        info.setText(sb.toString());
        info.setTextSize(13);
        info.setPadding(0, pad, 0, pad);
        ll.addView(info);

        Button unlock = new Button(this);
        unlock.setText("解锁全部（" + locked.size() + " 个）");
        unlock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int ok = 0;
                int fail = 0;
                for (String p : locked) {
                    try {
                        dpm.setUninstallBlocked(null, p, false);
                        ok++;
                    } catch (Throwable t) {
                        fail++;
                    }
                }
                Toast.makeText(Rescue.this,
                        "已解锁 " + ok + " 个，失败 " + fail + " 个",
                        Toast.LENGTH_LONG).show();
                finish();
            }
        });
        ll.addView(unlock);

        TextView hint = new TextView(this);
        hint.setText("\n用法（需要 root）：\n"
                + "su -c 'am start -n io.github.permissiontoolbox/.Rescue'\n\n"
                + "本页面不会修改任何系统文件，只调用 DevicePolicyManager 解除卸载限制。");
        hint.setTextSize(12);
        hint.setTextColor(Color.GRAY);
        ll.addView(hint);

        sv.addView(ll);
        setContentView(sv);

        if (Build.VERSION.SDK_INT >= 21) {
            try {
                getWindow().setStatusBarColor(Color.WHITE);
            } catch (Throwable ignored) {
            }
        }
    }
}
