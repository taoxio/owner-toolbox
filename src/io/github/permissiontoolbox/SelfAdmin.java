package io.github.permissiontoolbox;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PersistableBundle;
import android.util.Log;
import android.widget.Toast;

/**
 * 设备管理接收器。
 *
 * 平时不激活，作用只有一个：当 Dhizuku 用 transferOwnership() 把「设备所有者」
 * 转给本工具时，目标组件必须是声明了 BIND_DEVICE_ADMIN、带 device_admin 元数据、
 * 且 xml 里有 <support-transfer-ownership /> 的 DeviceAdminReceiver。
 *
 * 注意：xml 里少了 support-transfer-ownership 这一行，DPM 会直接抛
 *   IllegalArgumentException: Provided target does not support ownership transfer
 */
public final class SelfAdmin extends DeviceAdminReceiver {

    private static final String TAG = "UL";

    @Override
    public void onEnabled(Context context, Intent intent) {
        Log.i(TAG, "SelfAdmin 已激活");
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        Log.i(TAG, "SelfAdmin 已取消激活");
    }

    /** 所有权转移成功后回调（在成为新所有者的一方触发） */
    @Override
    public void onTransferOwnershipComplete(Context context, PersistableBundle bundle) {
        Log.i(TAG, "所有权转移完成，本工具现在是设备所有者");
        Toast.makeText(context, "所有权已转移给 Owner Toolbox", Toast.LENGTH_LONG).show();
    }
}
