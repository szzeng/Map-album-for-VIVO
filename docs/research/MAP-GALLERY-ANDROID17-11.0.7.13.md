# vivo 图库 11.0.7.13 接口访问调查

实测设备：X300 Pro（V2502A），系统 `PD2502E_A_17.1.15.4.W10`，图库 `11.0.7.13`，图迹 `0.4.4`。检查时图库 Provider 仍注册，图迹及只读探针均获 `com.android.gallery3d.permission.GalleryDataProvider` 权限。

图迹提示接口不可用，诊断为 `null provider cursor`。独立只读探针能够读取主卷可见照片 ID 数量；以 20 个和 1 个已授权 ID 查询 `mediaextra` 均返回 null。分别测试单 ID、IN、无匹配 ID、不同投影也返回 null；这些实验未记录照片 ID、路径或坐标。结果不能将 null 解释为无 GPS 或空图库。

对当前设备图库 APK 定向反编译显示：`GalleryDataProvider.query` 在 URI 分发前调用调用方检查；不通过时直接返回 null。检查对同 UID 放行，其他 UID 查询各包的 ApplicationInfo flags，仅当至少一个包具有系统应用或更新后的系统应用标记时放行。图迹是普通安装应用，不具备这些标记。已有旧版证据 `evidence/B-code-excerpts.txt` 的同一 query 入口没有该前置检查。此静态证据和实测现象一致，表明新版图库增加的调用方限制是本设备报错的原因；不能据此断言所有 vivo 机型、图库版本都一样。

此前接口正常权限声明仍存在，但不足以获得新版接口访问。没有发现可由普通第三方应用使用、并保持原有只读图库 GPS 索引设计的替代接口；恢复支持需要 vivo 提供可授权接口，或另行设计并征得用户同意使用其他数据来源。不要将空 Cursor 当作空结果，也不要依据此单一现象断定全部图库数据库故障。

探针 `query_shapes` 只输出查询结果类型，实际 ID 仅用于进程内构造查询。构建脚本补齐了与当前数据层共享的类型和 Java 8 编译配置。

## 替代入口的针对性调查

分析设备安装的相册 APK（SHA-256 `6eec10541e5cc337c4146439b236b406c886656bd1bd9c0eb8de21ea10522640`）。足迹地图读取路径 `com.vivo.data_api.footprint.b` 依旧可按媒体 ID 从媒体扩展数据取得坐标；地图 Activity 在 Manifest 标记为不导出，内部读取路径不能直接视为普通应用接口。

| 候选 | 新版静态证据 | 独立探针实测 |
| --- | --- | --- |
| `com.vivo.gallery3d.mediaextra/MediaExtraTable` | `MediaExtraOpenDao` 读权限检查要求 `com.vivo.gallery3d.permission.MediaExtraProvider`，设备注册为签名或特权权限 | 使用不存在的 ID 查询返回 null，无法据此判断表中是否有数据 |
| `com.open.gallery.smart.provider` 的 `getLocationSet` | `SmartGalleryOpenDao` 要求通过厂商配置的包名及签名校验或持有签名权限 `SMART_GALLERY_ACCESS`。可见代码中地点集合组织为城市、数量、封面等相册信息；尚未证明有逐照片坐标输出 | 普通探针调用结果没有 `location_set_json` 键；不代表地点集合为空 |
| Android MediaStore 经纬度列 | 官方契约自 API 29 起对外返回 null | 对一条可见照片查询，两列均为 null；单张结果不能判断该照片是否带 GPS |

智能图库代码包含预置及配置下发的授权包与签名校验，表明厂商可能存在合作方授权机制，但未找到图迹可申请该权限的公开契约，且地点集合能否用于恢复逐照片坐标尚无证据。此前测试通过 ADB 授予独立探针读取图片权限，测试后已卸载探针。没有读取照片原文件。

公开 Android 替代路线是取得照片位置权限后，按可见照片 URI 读取原始位置元数据；视频可使用媒体元数据读取器。该路线需要读取媒体文件，改变项目不重新扫描 EXIF 的既有约束，需作为单独方案验证授权、耗时和覆盖率，不能静默切换。官方资料：[媒体文件位置读取](https://developer.android.com/training/data-storage/shared/media#location-information)、[ImageColumns](https://developer.android.com/reference/android/provider/MediaStore.Images.ImageColumns)。

## 地图缓存和调用方身份

新版 `MapClusterSnapshot` 的结构包含照片 ID、经纬度、类型和聚类。`cy.a` 通过 `com.vivo.data_api.utils.b.m` 在相册专属外部缓存目录读取 `footprint_cluster_cache.bin`。在原生相册依次进入“搜索 → 旅程与地点 → 更多 → 地点 → 地图”，确认前台为 `FootprintMapActivity`。进入前、页面打开期间和退出后多次检查均未找到文件。DEX 直接调用中发现快照读取、校验、转换和清除，未定位到构造并保存快照的调用。无法排除其他触发条件或动态实现，当前没有可供导入的快照。[Android 存储限制](https://developer.android.com/about/versions/11/privacy/storage)也限制普通应用对其他应用专属目录的访问。

`GalleryDataProvider` 的新判断由系统提供的 Binder UID 对应的应用标记决定；普通应用仅更改名称或声明权限不能获得系统应用身份。智能图库另行核对厂商配置的包名及签名，无法据此认定存在公开申请渠道。设备为 `ro.debuggable=0`、`ro.secure=1`，这些属性本身不证明设备是否存在其他管理工具或 root。

## 升级后的位置来源与授权复核

相册足迹读取器 `footprint.d.g` 调用 `ky.v.a(false)`。它和 `footprint.b.f` 都使用 `dy.c.e` 判断媒体源。可见的两条读取路径如下，未对运行时实际选中的路径作推断。

1. 启用图库媒体源时，`s30.b` 指向 `com.vivo.gallery.media.provider/gallery_media/normal`，读取器请求经纬度列。图库清单和实机包管理器均显示该服务需要签名或特权权限。没有发现向图迹授予整个集合读取权的用户入口。
2. 另一分支通过 `gy.i` 取得 MediaStore 文件列表，再经 `footprint.b.d → mediaextra.g.L/M` 按 ID 从前述 MediaExtraTable 取坐标。缺少坐标列时也能走该扩展表。单有文件列表不足以还原地图。

相册 APK 的 `openAlbum` 和 `searchAlbum` 返回状态、相册名或关键词及消息。搜索支持地名，但没有逐媒体坐标字段。`GalleryExportActivity` 可见分支负责相似照片、共享相册等页面。权限对话框返回状态值，未发现提供索引授权的流程。`GalleryDataService` 负责清理等操作，`PdsService` 的场景标签和换机服务有调用方校验，分享服务处理选中 URI。以上为静态分析，未调用写入、清理或迁移操作。

当前设备的 MediaProvider APK 与本地副本 SHA-256 均为 `32b4f461bb04b90c44aabdab5d7ed59ae62b18052bf76c1d7c379c8ae0f161e6`，与此前 MAP-001 的版本哈希不同。用仓库的 InspectApk 定向复核，JADX 有部分反编译警告，以下结论限于可见分支。

- `ModernMediaScanner.populateImageGeolocationCoordinates` 在从 EXIF 取得坐标后将其加入媒体记录写入参数。未读取数据库实际行，无法判断覆盖率或与相册位置的一致性。
- `MediaProvider.queryInternal` 对非自身查询将经纬度列加入过滤列表，`updateProjectionToFilterColumns` 和 `constructNullProjectionForExpression` 将对应列置空。此判断不依赖照片位置读取权限。与 [Android 公开字段约定](https://developer.android.com/reference/android/provider/MediaStore.Images.ImageColumns#LATITUDE)一致。

本轮仅验证复用原生索引的可能性，未读取照片 EXIF，未修改图迹、申请新权限或重建索引。

## 选图、单张地图与换机数据

以下为本机 APK 的静态检查。未触发换机或备份，未读取原图及迁移数据。

- 系统选图器 16.0.1.1 声明的 MediaExtra 权限为签名或特权级。系统媒体服务的 PickerUriResolver 按 PickerMediaColumns 处理查询。[系统选图器的位置授权](https://developer.android.com/reference/android/provider/MediaStore#EXTRA_REQUEST_LOCATION_METADATA_ACCESS)涉及打开已选媒体时可用的元数据，未找到可直接返回位置索引的字段。
- 原生相册的“在地图上显示”分支（`com.android.gallery3d.ui.l2.t0` → `com.android.gallery3d.util.y1.C0`）用 Android VIEW 和 `geo:` 传递一对坐标。该方法没有附带照片 ID 或媒体 URI。即使图迹接收这个操作，也只能定位单个点，无法据此恢复照片对应关系。未验证该菜单在本机的显示条件。
- 相册迁移模块是另一条值得保留的线索。`BackupRestoreMultiFile` 使用的默认模块列表（`com.vivo.easytransfer_api.module.d.b`）注册了第 12 项 `MediaExtraTransfer`。它的 `collectDataFromMediaExtraTable` 查询原生扩展表，`MediaExtraTableTransferBean.initValueFromCursor` 读取媒体 ID、经纬度、路径和类型，基类 `saveDBDataToFile` 有把有效记录序列化为 JSON 数组的逻辑。第 15 项 `SearchLocationTransfer` 处理坐标与地址映射，不能单独代替逐照片位置表。
- 部分迁移列表（`module.d.a`）只注册 6、4、40、13、14，未包含第 12 项。迁移服务初始化会核验调用方。上述 JSON 属于迁移过程的中间数据，未证实[互传电脑备份](https://bbs.vivo.com.cn/newbbs/thread/38004904)会包含它或允许用户单独导出。只有在用户能从正常导出流程获得可读文件、并能核对当前获授权媒体的身份与时效时，才可评估一次性导入。它不能恢复原接口的实时查询。
