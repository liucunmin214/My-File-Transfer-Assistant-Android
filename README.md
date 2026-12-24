# My File Transfer Assistant · Android

My File Transfer Assistant（MFTA）的 Android 客户端。手机与 Windows 电脑连在同一个局域网，就能互相发现、互相发送文件，数据不经过任何服务器。

与桌面版共用同一套传输协议，因此**手机和电脑可以互相收发**，不需要两边都装同一个平台的版本。

## 功能

- **自动发现**：UDP 广播列出同一局域网内的设备，也可以手动填写对方 IP 和端口
- **发送文件**：通过系统文件选择器多选文件，支持整个文件夹（递归保留子目录结构）
- **接收服务**：前台服务常驻监听，可同时接收多台设备的文件，同名文件自动改名
- **实时进度**：逐文件显示百分比、已传大小与速度，失败时给出原因
- **设置**：设备昵称、TCP 端口、UDP 端口
- **浅色界面**：与桌面版同一套配色（靛紫 `#5B3DF5`）

## 协议兼容

| 用途 | 端口 | 说明 |
|---|---|---|
| 设备发现 | UDP 51830 | 广播文本 `FT Q <id> <name> <tcp_port>`，对方回 `FT R ...`，8 秒未更新即剔除 |
| 文件传输 | TCP 51831 | 帧 = 4 字节大端总长度（含类型字节）+ 1 字节类型 + 载荷 |

消息类型：

- `HELLO(1)`：文件数量 + 每个文件的大小与 UTF-8 相对路径
- `DATA(2)`：文件序号 + 偏移 + 块长度 + 数据
- `OK(4)`：文件序号 + 最终大小（接收端逐文件回执）
- `ERROR(9)`：UTF-8 错误文本

端口只在设置页修改，两边保持一致即可。

## 构建

不依赖 Gradle，直接用 Android 官方命令行工具构建：

```powershell
# 需要：JDK 11+、Android SDK 的 build-tools 与 platform
$env:JAVA_HOME = 'C:\path\to\jdk'
$env:ANDROID_SDK_ROOT = 'C:\path\to\android-sdk'

powershell -ExecutionPolicy Bypass -File .\build.ps1
```

产物输出到 `dist\MFTA-Android-1.0.0.apk`。

构建流程：`aapt2 compile` → `aapt2 link` → `javac` → `d8` → `jar`（写入 classes.dex）→ `zipalign` → `apksigner`。

签名使用 `%LOCALAPPDATA%\MFTA\mfta-release.jks`，首次构建会自动生成；正式分发前请替换为你自己的密钥库。

## 目录结构

```
app/src/main/AndroidManifest.xml
app/src/main/java/com/myfiletransfer/assistant/
  MainActivity.java      四页界面：发送 / 接收 / 设置 / 关于
  Discovery.java         UDP 设备发现
  TransferClient.java    TCP 发送端
  ReceiveService.java    前台接收服务
  Ui.java                统一配色与控件
  Models.java            数据模型与配置存储
app/src/main/res/        图标与主题资源
build.ps1                命令行构建脚本
```

## 已知限制

- 传输为明文 TCP，**没有加密与身份认证**，请只在可信局域网内使用
- 接收端信任发送方给出的相对路径，已过滤 `..` 与非法字符
- 暂不支持自定义保存目录与主题配色，接收文件固定保存到「下载/MFTA」
- 仅 Android 7.0（API 24）及以上

## 许可证

[MIT](LICENSE)