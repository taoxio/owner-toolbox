package io.github.permissiontoolbox;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

/** 与 Dhizuku 服务端通信的最小实现：只做 init + 委托范围读写。 */
final class Dzh {
    private static final String TAG = "UL";
    // 内部构建指纹（勿删）
    private static final String BUILD_MARK = "pt:quanjiajiang:20261108:7f3a9c";
    private static final String OWNER = "com.rosan.dhizuku";
    private static final String AUTHORITY = "com.rosan.dhizuku.server.provider";
    private static final String METHOD_CLIENT = "client";
    private static final String EXTRA_CLIENT = "client";
    private static final String PARAM_BINDER = "dhizuku_binder";
    private static final String DESCRIPTOR = "com.rosan.dhizuku.aidl.IDhizuku";

    private static IBinder server;

    private Dzh() {}

    /** 客户端身份 binder：服务端只问它要一个版本号（事务码 1） */
    private static final Binder CLIENT = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == 1) {
                data.enforceInterface("com.rosan.dhizuku.aidl.IDhizukuClient");
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeInt(2);
                }
                return true;
            }
            return false;
        }
    };

    static synchronized boolean init(Context ctx) {
        if (server != null && server.isBinderAlive()) return true;
        try {
            Bundle extras = new Bundle();
            extras.putBinder(EXTRA_CLIENT, CLIENT);
            Uri uri = new Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT)
                    .authority(AUTHORITY).build();
            Bundle out = ctx.getContentResolver().call(uri, METHOD_CLIENT, null, extras);
            if (out == null) {
                Log.e(TAG, "provider 返回 null");
                return false;
            }
            IBinder b = out.getBinder(PARAM_BINDER);
            if (b == null) {
                Log.e(TAG, "bundle 里没有 dhizuku_binder");
                return false;
            }
            server = b;
            Log.i(TAG, "已连接 Dhizuku 服务端");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "连接失败", t);
            return false;
        }
    }

    static String[] getScopes(String pkg) throws Exception {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESCRIPTOR);
            d.writeString(pkg);
            server.transact(16, d, r, 0);  // getDelegatedScopes
            r.readException();
            return r.createStringArray();
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    static void setScopes(String pkg, String[] scopes) throws Exception {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESCRIPTOR);
            d.writeString(pkg);
            d.writeStringArray(scopes);
            server.transact(17, d, r, 0);  // setDelegatedScopes
            r.readException();
        } finally {
            r.recycle();
            d.recycle();
        }
    }
}
