# 依赖 jar（不入库）

`build.sh` 需要以下文件放在本目录，仓库里不包含它们（体积大、来源各异）。

| 文件 | 从哪来 |
|---|---|
| `android.jar` | Android SDK → `platforms/android-36/android.jar`（也可用任意 ≥ API 23 的 platform） |
| `r8.jar` | R8/D8 发行包：<https://r8.googlesource.com/r8> 或 Maven `com.android.tools:r8` |
| `shizuku-api.jar` | Shizuku 13.x 的 `dev.rikka.shizuku:api`（aar 解包取 classes.jar 亦可） |
| `shizuku-provider.jar` | 同上，`dev.rikka.shizuku:provider` |
| `shizuku-aidl.jar` | 同上，`dev.rikka.shizuku:aidl` |
| `shizuku-shared.jar` | 同上，`dev.rikka.shizuku:shared` |

放置后目录应类似：

```text
lib/
├── android.jar
├── r8.jar
├── shizuku-api.jar
├── shizuku-provider.jar
├── shizuku-aidl.jar
└── shizuku-shared.jar
```

签名密钥不放这里：`keystore/` 已在 `.gitignore` 中，请自行保管，丢失后无法覆盖升级。
