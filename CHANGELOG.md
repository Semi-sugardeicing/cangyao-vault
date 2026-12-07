# 版本存档

每个版本在 [Releases](https://github.com/Semi-sugardeicing/cangyao-vault/releases) 里都留了对应的 APK，
可以一直往下翻。下表按时间倒序。

| 版本 | 时间 | 主要变化 | 下载 |
| --- | --- | --- | --- |
| **v1.4.1** | 2026-12-06 | 局域网搬家改用 P-256 ECDH 当场协商密钥（6 位码只配对）；从文字里挑；认不准给候选；修一把新手向问题 | [APK](https://github.com/Semi-sugardeicing/cangyao-vault/releases/download/v1.4.1/cangyao-vault-v1.4.1.apk) |
| v1.4.0 | 2026-12-06 | 局域网搬家第一版、引导重写、删除二次确认、剪贴板敏感标记 | **已撤下**（见下） |
| v1.3.1 | 2026-12-06 | 上线前清理：去演示措辞、设置页不再声称内置模型、签名补 v3 | [APK](https://github.com/Semi-sugardeicing/cangyao-vault/releases/download/v1.3.1/cangyao-vault-v1.3.1.apk) |
| v1.3.0 | 2025-12-05 | 矢量图标（两纸 + 钥匙）、检查更新、语音输入、OCR 超时保护、库读不出不再整机崩 | [APK](https://github.com/Semi-sugardeicing/cangyao-vault/releases/download/v1.3.0/cangyao-vault-v1.3.0.apk) |
| v1.2.0 | 2025-12-02 | 密码锁全链路（密码 / 验证器 / 恢复码）、首次引导、开发者重置入口 | [APK](https://github.com/Semi-sugardeicing/cangyao-vault/releases/download/v1.2.0/cangyao-vault-v1.2.0.apk) |
| v1.1.0 | 2026-11-30 | 打开密码、语音输入、引导页、明文 10 秒盖回 | [APK](https://github.com/Semi-sugardeicing/cangyao-vault/releases/download/v1.1.0/cangyao-vault-v1.1.0.apk) |
| v1.0.0 | 2026-11-27 | 第一版：手动新增、列表、脱敏详情、搜索、回收站、本地备份 | [APK](https://github.com/Semi-sugardeicing/cangyao-vault/releases/download/v1.0.0/cangyao-vault-v1.0.0.apk) |

## 关于 v1.4.0

v1.4.0 的「换新手机」用 6 位码派生加密密钥，而码是通过 UDP 广播明文发出去的：
同一网段的人抓到码就能解开传输内容。v1.4.1 已改成两台机当场协商 P-256 ECDH 密钥，
码只用于配对。**v1.4.0 的 APK 已从 Releases 撤下，不再提供下载**；
如果你手里有这个包，请换成 v1.4.1，并避免在不可信网络里使用该功能。

## 每个版本能装吗

都是同一个自签名证书打的，可以覆盖安装升级（数据保留）。
跨大版本降级（例如 v1.4.1 装回 v1.2.0）需要先卸载，会丢数据——升级请往前装。

