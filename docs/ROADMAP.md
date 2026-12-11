# 权限工具箱 · 改进路线与备份说明

> 更新：2026-11-08
> 当前版本：**1.5.2**（versionCode 38）
> 包名：`io.github.permissiontoolbox`
> 签名：`CN=quanjiajiang`（全版��统一，**不可更换**）

---

## 一、先说结论：现在是什么状态

| 项 | 状态 |
|---|---|
| 功能 | 借 Dhizuku 的 Device Owner 权限，对应用 `setUninstallBlocked` |
| 界面 | 底部三标签（权限 / 应用 / 关于），卡片式列表，点卡片切换锁定 |
| 已锁定 | 21 个包（含本工具自锁、Agora、Dhizuku、Termux 系等） |
| 源码 | `~/dhclient/`（构建） + `~/permission-toolbox/`（仓库副本） |
| 构建 | `bash ~/dhclient/build.sh` → `build/UninstallLock.apk`（约 10 秒） |
| 分发 | GitHub 仓库已建，**账号申诉中**；APK 暂未公开分发 |
| 已知限制 | 重启后是否保持锁定**尚未验证** |

---

## 二、已完成（时间线，作为"这是自己做的"的证据）

| 日期 | 事项 |
|---|---|
| 2026-11-07 09:2x | 首个可用版本（包名 `com.agora.uninstalllock`），手写 Dhizuku AIDL 桩 |
| 2026-11-07 09:4x | 突破关键点：事务码 **16/17**（源码里的 15/16 是错的）；Android 15+ 需 `delegation-block-uninstall` |
| 2026-11-07 11:1x | 定型 v3.0 界面（三标签 + 卡片列表），开启自锁保护 |
| 2026-11-07 15:5x | 推 GitHub，Release v3.2 |
| 2026-11-07 16:5x | v1.5.1（versionCode 37），包名改为 `io.github.permissiontoolbox` |
| 2026-11-08 11:0x | **v1.5.2**：加入两条构建标记（溯源用），同步仓库并提交 |

**提交记录**（`~/permission-toolbox`）：
```
3fc88de  v1.5.2：加入构建标记（溯源用）
a133331  包名改为 io.github.permissiontoolbox，版本 1.5.1
3c66a0e  权限工具箱 v1.1：基于 Dhizuku 的禁止卸载工具
```

---

## 三、待办清单

### P0 · 地基（不动 Shizuku，纯本地改动）

1. **列表性能**
   现状：`buildList` 同步取图标 + 逐个 `isUninstallBlocked`（binder 调用），应用一多就卡。
   做法：后台线程加载 + 图标缓存（`LruCache`）+ 锁状态延后查询。
2. **已锁应用置顶 / 只看已锁筛选**
3. **「全部锁定」按钮**（目前只有全部解锁）
4. **Dhizuku 激活引导**（未连接时给出步骤或链接，现在只显示"未连接"）

### P1 · 体验

5. 深色模式（现为强制浅色 `Theme.Material.Light.NoActionBar`）
6. 误点撤销（点卡片立即生效 → 加 3 秒撤销条）
7. 「显示系统应用」开关
8. Dhizuku 版本检测（过旧提醒）
9. 失败原因细化（未授权 / 委托缺失 / Dhizuku 未运行，分开提示）

### P2 · 进阶

10. 锁定清单导出 / 导入（换机、清数据后能恢复）
11. 英文界面（面向国际用户）
12. 崩溃日志导出
13. 大字体适配

---

## 四、功能扩展：接 Shizuku

### 4.1 先搞清楚边界（很重要）

```
Dhizuku = Device Owner  →  能调 setUninstallBlocked  →  防卸载只有这条
Shizuku = adb shell     →  能跑 pm 命令，设不了卸载锁
```

**结论：Shizuku 不能给"防卸载"兜底，它的价值在于扩展其它能力。**

### 4.2 能加的能力

| 功能 | 命令 | 风险 |
|---|---|---|
| 冻结 / 禁用应用 | `pm disable-user --user 0 <pkg>` | 低，可 `pm enable` 恢复 |
| 解除冻结 | `pm enable <pkg>` | 无 |
| 卸载系统应用（对用户） | `pm uninstall --user 0 <pkg>` | 中，可 `cmd package install-existing` 恢复 |
| 清缓存 | `pm clear <pkg>` | **高，会清数据，必须二次确认** |
| 查看签名 / 权限 / 安装时间 | `dumpsys package <pkg>` | 无 |

### 4.3 最省事的接入方式

**不要啃完整 Shizuku API（一堆 AIDL，性价比低）。用一条命令通道：**

```java
Shizuku.newProcess(
    new String[]{"sh", "-c", "pm disable-user --user 0 " + pkg},
    null, null);
```

权限申请：

```java
Shizuku.requestPermission(0);   // 弹一次授权框
```

**代价**：比直接调 API 慢几十毫秒 —— 这个场景完全无所谓。

### 4.4 已知的坑

1. **官方 AAR 可能解不了**：Shizuku API 若是 Java 21 字节码，Termux 的 `dx` 处理不了（Dhizuku 就踩过），可能要手写 binder 桩或直接用 `newProcess` 绕开。
2. **Shizuku 每次开机要重启**：它靠无线调试或 adb 启动，重启失效；Dhizuku 是 Device Owner，重启仍在。
3. **两套权限来源共存**：代码要处理"哪条路可用"，UI 上要能看出来当前走的是哪条。

---

## 五、推进顺序（按这个做，别跳）

```
第一步   P0 的 ①②③④        —— 一周内碎片时间
第二步   接 Shizuku + 只做"冻结"一个功能 —— 半天验证通路
第三步   加"卸载系统应用" + 撤销入口
第四步   导出/导入、批量规则
```

**原则：一次只加一个功能，跑通了再加下一个。** 构建只要 10 秒，小步快跑。

---

## 六、不能忘的三条

1. **keystore 不能换**
   `~/dhclient/keystore/quanjiajiang.jks`（pass `agora2026`，alias `quanjiajiang`）
   换了签名，老版本无法覆盖安装。**目前只存在这台手机上，务必另存一份。**

2. **高风险功能必须有撤销路径**
   `pm clear`、`pm uninstall` 这类，必须二次确认 + 给恢复方法。

3. **构建标记别删**
   ```
   MainActivity.BUILD_TAG = "PT-1.5.2-20261108-quanjiajiang-7f3a9c"
   Dzh.BUILD_MARK        = "pt:quanjiajiang:20261108:7f3a9c"
   ```
   用于溯源，反编译可见，正常使用无感。

---

## 七、发布相关

- GitHub 账号（`gdd528255vfdbtn`）2026-11-07 被风控限制，已提工单 **#4968591**，等待人工回复
- 账号恢复前**不要推送**；本地已提交到 1.5.2
- 发布注意：**新账号别用脚本批量推 + 别急着挂 APK 附件**，先推代码稳定一段时间
- APK 分发建议放别处（Gitee / 网盘），GitHub 保持纯源码
