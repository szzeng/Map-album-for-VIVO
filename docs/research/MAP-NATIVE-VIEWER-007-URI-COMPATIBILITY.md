# MAP-NATIVE-VIEWER-007：文件管理器风格普通 URI 验证

研究日期：2026-12-02。**单张照片身份检查失败，按停止条件结束；未打开后续聚合，也未测试其他参数组合。** 因而该方案目前不适合采用，且不能判断它是否污染后续队列。

## 测试条件

使用 vivo V2502A、Android 17 / OriginOS 7、vivo 相册 11.0.6.8；从图迹实验包的真实地图单张标记发起，应用 UID 10408。该单张是 006 的同一照片；原计划使用 006 的同一 936 张纯照片聚合及零基目标 909，但单张检查失败后没有打开聚合。

在启动前分别查询所选照片的 `external_primary` 和 `external` 图片 URI：两边的 ID、显示名称、大小、修改时间与 bucket 元数据相符；再分别读取该照片的内容并计算 SHA-256，两份内容哈希一致。该检查针对所选的单个媒体，未根据 ID 相同直接假定身份，也未重新扫描图库。为保护隐私，本报告不记录具体媒体 ID、URI 后缀或文件名。

Debug 实验入口构造的 Intent：显式 `com.vivo.gallery/com.android.gallery3d.app.Gallery`、`ACTION_VIEW`、`content://media/external/images/media/<所选ID>`、`image/*`、`FLAG_GRANT_READ_URI_PERMISSION`。代码未添加 `local_file_custom_flag`、`local_file_custom_id_list`、`local_file_custom_index`、`thumbnail_data`、`EXTRA_STREAM` 或 ClipData。图迹诊断记录确认 MIME、授权及列表/缩略图/stream/ClipData 状态，系统 Activity dump 显示相应的 action、URI 类型与 flag，且未显示 extras；代码也未写入这些键。

## 唯一一次结果

1. 对 vivo 相册执行 `force-stop` 并确认主进程退出。
2. 在图迹地图点击 006 的同一单张标记，选择唯一指定的 `external` + `image/*` Debug 入口。Activity dump 确认由图迹实验包启动，Gallery PID 为 24481。
3. 相册页面显示 **936/78666**；详情名称与所选照片经 MediaStore 核对的名称不同。这是页面身份不匹配的证据，显示计数不代表传入了一个 78666 项队列；未独立确定实际显示照片的内部媒体 ID。
4. 按要求立即停止，不返回图迹打开 936 项聚合。因此后续目标位置、后续媒体身份及两次调用 PID 一致性均为 **未测试**，不能推断通过或失败。

实验包在独立 Debug 工作树中构建；首次覆盖安装被设备拒绝，用户解锁后安装成功，未卸载应用或清除数据。未修改 Release 正式调用、MediaStore 或 vivo Provider。此次仅一次样本，不能据此概括所有照片或所有 vivo 版本；就本次验收而言，单张身份已失败，不建议进入正式功能改造。
