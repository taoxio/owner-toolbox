# Owner Toolbox（权限工具箱）

**用 Android 的 Device Owner 能力管理自己手机上的应用**：锁定卸载、批量策略、看清授权状态。

- 🔒 完全离线：manifest 里没有 `INTERNET` 权限，系统层面就没有网
- 🧩 不常驻：没有服务、没有自启、没有定时任务，用完可以直接关
- 📜 开源可审计：aapt + javac + D8 手工构建，源码即产物，见 [自行编译](#自行编译)
- 🩺 附带「安全排查」：看清设备上谁拿着设备所有者 / 管理员 / 无障碍 / 使用情况访问

> 仅供管理**自己拥有**的设备。请勿用于未经同意的他人设备。

## 功能

### 应用管理

| 功能 | 说明 |
|---|---|
| 禁止卸载 | 给指定应用加上系统级「不可卸载」，设置里点卸载会被拦截 |
| 冻结 / 恢复 | 暂停应用运行，数据保留 |
| 隐藏 / 恢复 | 从桌面与应用列表隐藏 |
| 运行时权限 | 逐个允许 / 撤销相机、麦克风、位置等权限；有 root / Shizuku 时走 shell 通道，撤销不会被系统重新授予 |
| 危险分级 | 按已授予的危险权限数量标「高 / 中 / 低 / 无」，列表按危险程度排序 |
| 应用详情 | 概览 / 权限 / 组件 / AppOps / 应用数据 / 备份恢复 六个标签页 |
| 快速拖动 | 列表右侧拖动条，长列表可快速定位 |

### 设备策略

| 分组 | 策略 |
|---|---|
| 设备限制 | 禁用相机、禁止截屏录屏、禁用状态栏下拉 |
| 用户限制 | 禁止安装应用、禁 USB 文件传输、禁恢复出厂、禁止新增用户、禁用调试 |

### 安全排查

一屏看清这台设备上谁拿到了高权限，并按组合规则标出可疑项：

- 设备所有者 / 配置文件所有者 / 设备管理员（含组件名）
- 已开启的无障碍服务
- 拥有「使用情况访问」「悬浮窗」「通知使用权」的应用
- 判定：同时具备「管理员 + 无障碍」「无障碍 + 使用情况」「管理员 + 使用情况」→ 标红

页内可做的事只有应用页做不到的几件：撤销设备管理员、清空全部无障碍、强制移除被管理员挡住的包。

### 其它

- 可选密码保护（解锁他人锁定、释放设备所有者需要密码）+ 一次性恢复码
- 自救面板：主界面异常时从 root shell 唤起的独立页面

## 截图

![screenshot](docs/screenshot.png)

## 安装

1. 到 [Releases](https://github.com/taoxio/owner-toolbox/releases/latest) 下载最新 `APK`
2. 允许浏览器或文件管理器「安装未知应用」
3. 自签名包必然触发「未知来源 / 可能有害」提示，选择**仍要安装**
4. 打开 App，按 App 内「设备」页的状态提示激活

- 最低 **Android 6.0**（API 23），开发环境 **Android 16**
- 自签名分发，介意可在 Release 页核对 SHA-256

## 激活方式

| 你的情况 | 怎么做 | 难度 |
|---|---|---|
| 手机已 root | App 内「设备」→「设备所有者管理」→ **② 用本机 root 一键接管** | 最简单 |
| 没 root，愿意折腾 | 装 [Shizuku](https://shizuku.rikka.app/)，用「无线调试」启动它，再在 App 内 **① 通过 Shizuku 接管** | 中等 |
| 只想管应用 | 装 [Dhizuku](https://github.com/Rosemoe/Dhizuku/releases) 并设为设备所有者，再在 App 内走「Dhizuku 授权（委托模式）」 | 中等 |
| 有电脑 | **③ 复制 adb 命令**，在电脑上执行 | 最麻烦 |

App 的「设备」页实时显示当前状态，先看那里。

## 自行编译

构建链刻意保持最小：**aapt 打包资源 → javac 编译 → D8 转 dex → apksigner 签名**，不依赖 Gradle/Android Studio，在 Termux（Android 上）就能跑通。

```bash
# 依赖（不入库，放到 lib/ 下，见 lib/README.md）
#   lib/android.jar        Android SDK platform 36
#   lib/r8.jar             R8/D8 发行包
#   lib/shizuku-api.jar    Shizuku 13.x（api/provider/aidl/shared 四个）
#   lib/shizuku-provider.jar
#   lib/shizuku-aidl.jar
#   lib/shizuku-shared.jar
#   keystore/你的.jks       自己的签名密钥（不入库）

./build.sh
# 输出：build/UninstallLock.apk
```

改动版本号的位置：`apk/AndroidManifest.xml` 的 `versionCode` / `versionName`。

### 目录结构

```text
apk/     AndroidManifest.xml（构建入口清单）
res/     图标与 device_admin.xml
src/     Java 源码（无第三方 UI 框架，全部原生 View）
lib/     依赖 jar（.gitignore 排除，按 lib/README.md 自备）
docs/    截图与路线图
build.sh 一键构建
```

## 权限说明

| 权限 | 用途 |
|---|---|
| Device Owner | 执行卸载拦截、设备策略 |
| `QUERY_ALL_PACKAGES` | 列出已安装应用供选择 |
| `MANAGE_EXTERNAL_STORAGE` | 仅用于在 App 数据外保存「曾设置过保护」的标记，防止清除数据绕过密码 |
| Dhizuku / Shizuku API | 委托模式下的调用通道 |

**没有 `INTERNET` 权限**，不存在联网上报的代码路径。

## 常见问题

**点功能没反应？** 还没激活。回「设备」页看状态，按上面的表选一条路。

**接管时报 `not allowed to set the device owner`？** 这台机器上 DO 已经有人（或其他限制：账号、多用户、工作资料）。换 Shizuku / Dhizuku 路线，App 日志会给具体原因。

**会偷偷联网吗？** 不会，manifest 没有 `INTERNET`。

**被锁住的应用怎么卸载？** 进应用详情页点「禁止卸载」解除锁定，再在系统里卸载；或释放设备所有者（会一并解锁）。

**忘记密码？** 用设置密码时生成的一次性恢复码重置。

**怎么彻底卸载本工具？** 先在「设备」页「释放设备所有者」，再从系统卸载。

## 贡献

- 提 issue 请附：机型、Android 版本、复现步骤、App 内日志
- 改代码请保持「零第三方 UI 依赖、可手工构建」这条线

## 免责声明

- 仅用于管理**你自己的**设备
- 不提供隐藏自身、远程控制他人设备、后台静默执行等功能
- 使用本工具造成的任何后果由使用者自行承担

## 作者

Taoxi

## License

[MIT](LICENSE)
