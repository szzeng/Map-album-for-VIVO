# MAP-009 EXIF benchmark

独立、只读的 Android APK，包名 `io.github.szzeng.exifbench`，版本 1.0，最低 Android 11（API 30），使用 AndroidX ExifInterface 1.4.1。不会联网、申请设备定位或所有文件访问权限，也不写媒体、建库或解码图片。实机测试期间保持屏幕常亮，结束后恢复。

## 构建和合成测试

Windows PowerShell，需 JDK 17 和 Android SDK platform/build-tools 34.0.0。构建脚本从 Google Maven 下载 ExifInterface 1.4.1 AAR 和 R8 8.6.17。构建、临时文件、下载依赖及本地测试签名密钥均位于忽略的 `build/` 下：

```powershell
$env:JAVA_HOME = "$env:TEMP\native-jdk\jdk-17.0.21.1+2"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
.\map009-exif-bench\build.ps1 -Sdk "$env:TEMP\native-sdk"
```

输出 `build/exif-bench.apk`；脚本验证 APK 签名。同一目录下保留密钥后可重复安装升级。R8 配置移除 AndroidX 的 `android.util.Log` 调用，避免解析器把原始 GPS 字符串写入日志；应用结果使用 `System.out`。核验：用 SDK 的 `dexdump -d` 检查最终 `classes.dex`，不得有 `Log` 写入调用；`isLoggable` 本身不输出内容。

合成测试不访问私人照片：

```powershell
New-Item -ItemType Directory -Force map009-exif-bench\build\core-tests | Out-Null
javac -encoding UTF-8 -d map009-exif-bench\build\core-tests map009-exif-bench\src\io\github\szzeng\exifbench\BenchCore.java map009-exif-bench\tests\io\github\szzeng\exifbench\CoreTest.java
java -cp map009-exif-bench\build\core-tests io.github.szzeng.exifbench.CoreTest
```

## 使用

安装后启动 `io.github.szzeng.exifbench/.MainActivity`。按屏幕按钮通过系统界面授予照片和位置元数据权限；拒绝任一必需权限时不会扫描。授权结束后手动按开始；启动不会自动扫描。授权全部或部分照片的范围在屏幕和汇总的 `scope` 中注明。测试过程中按停止、退后台、权限丢失或权限错误会结束后续读取，不自动续扫。每 100 张更新进度。一次运行只输出一行汇总；例如使用 `adb logcat -s System.out:I` 找正文前缀 `MAP009`。请记录机型、系统构建和充电状态，汇总不会读取这些信息。

从主卷只读取图片目录，排除待写入及回收站，ID 升序按固定种子 9009 分段抽样最多 1000 项。每项仅尝试一次，只打开原始只读文件描述符供 ExifInterface 读取元数据。ID、路径、URI、原始 EXIF 和坐标不进入应用汇总。分类数组顺序为 `gps,no_gps,invalid,open_failed,parse_failed,permission_failed`；各 `format_*` 是相同顺序的格式分组，六项相加为尝试数。`other` 包含其余 MIME；不支持的 MIME 归解析失败。空 GPS 表示未取得，不证明照片没有位置；无效值包括不在范围内、非有限值及 (0,0)。

`directory_ms` 是目录和抽样耗时 D；`scan_ms` 是从第一项开始到最后一项关闭的耗时 T；单张耗时 P50/P95 为最近秩统计，`batches_ms` 最后一项可能不足 100 张。堆数据是 Java 堆采样，不是进程内存峰值。`estimate_seconds` 仅在完成且没有打开、解析或权限失败时按 D + T×N/n 输出；否则为 unavailable。即使有估算，也应检查格式失衡或限速，必要时不采用外推；部分授权只适用于可见集合，且不含建库、地图渲染、后台调度或视频处理，不保证原生索引覆盖率。若目录阶段中止，`visible` 为中止前枚举数，并非完整可见数量。
