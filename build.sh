#!/data/data/com.termux/files/usr/bin/bash
set -e
cd "$(dirname "$0")"
echo "[$(date +%H:%M:%S)] build 开始"
rm -rf build/classes build/classes.jar build/dex build/classes.dex build/app.apk build/UninstallLock.apk
mkdir -p build/classes build/dex
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath lib/android.jar \
  -classpath lib/shizuku-api.jar:lib/shizuku-provider.jar:lib/shizuku-aidl.jar:lib/shizuku-shared.jar \
  -d build/classes $(find src -name "*.java")
echo "[$(date +%H:%M:%S)] javac 通过"
python3 -c "
import zipfile, os
z = zipfile.ZipFile('build/classes.jar', 'w', zipfile.ZIP_DEFLATED)
for root, _, files in os.walk('build/classes'):
    for f in files:
        p = os.path.join(root, f)
        z.write(p, os.path.relpath(p, 'build/classes'))
z.close()
"
java -Xmx1500m -cp lib/r8.jar com.android.tools.r8.D8 --min-api 23 \
  --lib lib/android.jar --output build/dex \
  build/classes.jar lib/shizuku-api.jar lib/shizuku-provider.jar lib/shizuku-aidl.jar lib/shizuku-shared.jar
echo "[$(date +%H:%M:%S)] dex 完成（D8）"
aapt package -f -M apk/AndroidManifest.xml -S res -I lib/android.jar -F build/app.apk
python3 -c "
import zipfile
with zipfile.ZipFile('build/app.apk','a',zipfile.ZIP_DEFLATED) as z:
    z.write('build/dex/classes.dex','classes.dex')
"
echo "[$(date +%H:%M:%S)] 打包完成"
# 签名密码不写死：优先环境变量 KS_PASS，其次 keystore/password.txt（都不入 git）
if [ -z "$KS_PASS" ] && [ -f keystore/password.txt ]; then
  KS_PASS="$(tr -d '\r\n' < keystore/password.txt)"
fi
if [ -z "$KS_PASS" ]; then
  echo "缺少签名密码：设置环境变量 KS_PASS，或把密码写进 keystore/password.txt" >&2
  exit 1
fi
export KS_PASS
apksigner sign --ks keystore/quanjiajiang.jks --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --ks-key-alias quanjiajiang --min-sdk-version 23 --out build/UninstallLock.apk build/app.apk
echo "[$(date +%H:%M:%S)] 签名完成"
ls -l build/UninstallLock.apk
