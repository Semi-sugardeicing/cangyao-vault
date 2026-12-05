# 藏钥 · 本地密码本

> v1.3.0 · Android 10 (API 29) 及以上 · Kotlin + Jetpack Compose

一个只把数据存在本机的 Android 密码本：保存 WiFi / 账号 / 密钥 / 蓝牙 / 其他记录，
支持发截图或说出来自动识别、逐条确认后入库。数据加密后存在本机，默认脱敏显示。

## 功能
- 本地保存、搜索、分类、回收站（30 天）、本地备份（设备绑定加密）
- 截图识别（ML Kit 离线中文）+ 口语识别（系统语音服务）
- 可选打开密码锁（只锁界面，不参与数据加密，忘了可用恢复码）

## 构建
需要 JDK 17+、Android SDK（platform 34 / build-tools 34.0.0）。

```bash
# 1. 复制 local.properties.example 为 local.properties，填 sdk.dir
# 2. 自备签名密钥：把 release.jks 放到 keystore/，在 local.properties 填
#    storePassword / keyAlias / keyPassword
./gradlew assembleRelease
```

> 签名密钥和口令请勿提交到仓库。可用 GitHub Secrets 在 CI 中注入。

## 隐私
无账号、无云端同步。记录加密后只存在本机私有目录，换手机没有密钥也解不开。
识别用的是系统离线能力，图片和文字都不出手机。

唯一联网的地方是「设置 → 关于 → 检查更新」：只有你自己进到这一页，App 才向 GitHub 查一次最新版本号，
不下载、不上传任何记录。启动时、在别的页面上都不会发任何请求。
