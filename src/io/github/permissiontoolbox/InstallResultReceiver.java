package io.github.permissiontoolbox;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;
import android.widget.Toast;

/**
 * 静默安装 / 静默卸载的结果回调。
 *
 * PackageInstaller 的 session 提交后，系统会通过我们传入的 PendingIntent
 * 把结果广播回来 —— 必须有一个带包名的接收器，否则结果丢失、用户看不到反馈。
 */
public final class InstallResultReceiver extends BroadcastReceiver {

    private static final String TAG = "UL";

    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE);
        String pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);

        String text;
        if (status == PackageInstaller.STATUS_SUCCESS) {
            text = "操作成功" + (pkg == null ? "" : "：" + pkg);
        } else if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // 没有 root/签名权限时，系统会要求用户点确认 —— 把确认界面拉起来
            Intent confirm = (Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(confirm);
                text = "请在系统弹窗里确认";
            } else {
                text = "系统要求确认，但拿不到确认界面";
            }
        } else {
            text = "操作失败（" + status + "）" + (msg == null ? "" : "：" + msg);
        }

        Log.i(TAG, "installer: " + text);
        Toast.makeText(context, text, Toast.LENGTH_LONG).show();
    }
}
