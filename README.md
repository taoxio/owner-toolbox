# Owner Toolbox

[⬇️ 下载最新版 APK](https://github.com/taoxio/owner-toolbox/releases/latest)

一个管理**自己手机**应用的 Android 小工具，靠 **Device Owner（设备所有者）** 权限干活：

- 卸载保护（重启后仍生效）
- 冻结 / 隐藏应用
- 撤销运行时权限
- 设备策略：相机、截图、USB、恢复出厂、新增用户、调试等
- 应用列表搜索、只看已锁
- 静默安装 / 卸载（有 root 时无弹窗）

**不联网**：APK 里没有 `INTERNET` 权限，不存在任何上传。可自行用 `aapt dump permissions` 核对。

## ⚠️ 装之前先看这个

这个 App **本身不带权限**。它必须先拿到 Device Owner，或拿到 Dhizuku 的委托，否则界面能打开、功能点不动。

| 你的情况 | 怎么激活 | 难度 |
|---|---|---|
| 手机已 root | App 内「设备」→「设备所有者管理」→ **② 用本机 root 一键接管** | 最简单 |
| 没 root，愿意折腾 | 装 [Shizuku](https://shizuku.rikka.app/)，用「无线调试」启动它；然后在 App 内 **① 通过 Shizuku 接管** | 中等 |
| 只想管应用 | 装 [Dhizuku](https://github.com/Rosemoe/Dhizuku/releases) 并让它成为 Device Owner，再在 App 内「Dhizuku 授权（委托模式）」 | 中等 |
| 有电脑 | **③ 复制 adb 命令**，在电脑上执行 | 最麻烦 |

动手前请先看 App 内「设备」页的实时状态，它会直接告诉你当前是哪一种。

## 安装

1. 点顶部 **⬇️ 下载最新版 APK**，得到 `OwnerToolbox-x.y.z.apk`
2. 允许浏览器或文件管理器「安装未知应用」
3. 如果系统 / Play 保护提示"未知来源""可能有害"，选择**仍要安装**（自签名包必然触发）
4. 打开 App，按上表激活

- 最低 **Android 6.0**（API 23）；开发者自测环境是 **Android 16**
- 自签名（非应用商店分发），介意的话可在 Release 页面核对 SHA-256

## 常见问题

**点功能没反应？**
还没激活。回到「设备」页看状态，按上表任选一条路。

**接管时报 "not allowed to set the device owner"？**
这台机器上 Device Owner 已经名花有主，或者系统不允许现在设置（不同厂商的账号 / 多用户 / 工作资料限制不一样）。换 Shizuku 或 Dhizuku 路线，App 里的日志会写具体原因。

**会不会偷偷联网、上传我的应用列表？**
不会，manifest 里没有 `INTERNET` 权限，系统层面就断了网。

**怎么完全卸载？**
先在「设备」页**释放设备所有者**，再从系统里卸载本 App。

## 免责声明

- 仅用于管理**你自己的**设备
- 不提供隐藏自身、远程控制他人设备、后台静默执行等功能
- 使用本工具造成的任何后果由使用者自行承担

## 作者

Taoxi

## License

MIT
