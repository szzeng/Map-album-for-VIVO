# MAP-NATIVE-VIEWER-003：vivo 原生照片浏览调用链

研究日期：2026-12-01。对象为 V2502A、相册 11.0.6.8，结论仅适用于已检查的代码和限定路径。**没有发现第三方可用的、等价于相册内部任意队列浏览的公开契约；现有私有队列在大队列已有错位现场，尚未确定根因，不建议据此改造生产接入。**

## 范围与方法

复用已保存的相册 APK 和 JADX 1.5.7 定向反编译结果；从设备只读拉取文件管理器和相机 APK，逐 DEX 扫描指令中的字符串、类型和成员引用，并对命中方法定向反编译。相册 SHA-256 `9205cd41b1f8f85fe2493788f25e145e563d8115d52691de1869da6024bfa175`，与此前设备活跃 APK 的哈希一致；文件管理器 `/system/app/BBKFileManager/BBKFileManager.apk` SHA-256 `203874932491ad05b79a0161d8cbbb443efacc98351425d28c8476fe7453771b`；相机 `/system/app/VivoCamera/VivoCamera.apk` SHA-256 `3a1f293b4f9108044d833d73ea83fa458737579722fb88dd8a91b23bb6b3ca55`。本次未做动态实验，运行观察引用此前报告。反编译局部有警告，尤其 `PhotoPage.y7`；以下是可见分支，不保证还原每个控制流。DEX 扫描覆盖三个 APK 的所有 DEX 指令引用；动态拼接、反射、native 代码、资源中名称及未检查 APK 不在否定结论之内。

研究时任务给定提交 `a3c555c` 在本地对象库不可用，当时 HEAD 为 `0b2f3b3`，工作区已有未提交改动；提交前从远程取得 `a3c555c`，研究报告以该提交为父提交。图迹现行启动器按当前工作区代码核对，既有改动未由本研究修改或回退，不能声称基于指定提交复现。证据：[关键 Java 摘录](evidence/MAP-NATIVE-VIEWER-003-code.txt)、[DEX 命中](evidence/MAP-NATIVE-VIEWER-003-dex-references.txt)、[相册 Gallery 完整指令引用](evidence/MAP-NATIVE-VIEWER-003-gallery-all-references.txt)、[扫描器](evidence/MAP-NATIVE-VIEWER-003-dex-scanner.java.txt)、[既有 APK 哈希](evidence/B-apk-hashes.txt)。DEX 扫描的偏移是 code unit，Java 行号是生成文件行号。

## 原生“照片”网格进入大图

```mermaid
flowchart TD
 A[GalleryTabActivity.onCreate] --> B[布局和 MainFragment ba.d]
 B --> C[照片 Tab: AllItemPage]
 C --> D[X8: 集合路径 + DataManager 取得集合 B8]
 D --> E[a4.a 网格数据加载器 / 网格视图]
 E --> F[网格监听 b5.r3.h: 单击 R9]
 F --> G[W9: a4.a.s 取当前媒体对象]
 G --> H[Bundle: 集合路径、媒体路径、index-hint、数量和动画状态]
 H --> I[d6.b0: StateManager 创建并压入 PhotoPage]
 I --> J[PhotoPage.y7: DataManager 获取集合及删除过滤包装]
 J --> K[新建 PhotoDataAdapter x3: 集合、媒体路径、位置]
 K --> L[异步装载与位置更新]
```

`GalleryTabActivity.w4` 添加 `ba.d`（日志称 MainFragment），该 Fragment 的照片 Tab 可见 `AllItemPage`；具体 Tab 控制器到首个页面的完整初始化分支本次未展开。`AllItemPage.X8` 从路径经 `B8 → DataManager.t` 取得 `ly.w`，创建 `a4.a`，关联网格渲染；监听器 `b5.r3.h` 在具体显示层级下调用 `R9`，正常打开分支进入 `W9`。部分缩放层级的单击先改变层级，选择模式也有其他行为，因此不能把每种单击都概括为打开大图。

`W9` 用同一网格加载器的 `s(i)` 取得 `hy.n`，把它的 **path 字符串**、现有集合 **path 字符串**、点击索引 `index-hint`、集合大小以及动画矩形、尺寸和滚动等状态放入 Bundle，调用 `mStateManager.b0(PhotoPage.class, 1, bundle)`。`d6.b0` 实例化页面、initialize/create/resume 并管理页面栈。**这条普通网格分支没有再次启动 Gallery Activity，也没有把 `a4.a` 或 `hy.n` 对象直接传给 PhotoPage。** `PhotoPage.y7` 根据路径经同一进程 DataManager 解析集合，通常再获得 `/filter/delete/{...}` 包装；集合对象和媒体对象由 DataManager 及其缓存解析，不能仅凭路径相同断言包装前后引用完全相同，也不等于完全不查询或不重建数据。

`PhotoPage` 使用同一 `x3`（PhotoDataAdapter）类新建浏览适配器，接收集合、当前媒体路径和索引。原生链路复用的是集合身份及进程内 DataManager 机制，而非把网格 Adapter 移交。网格 `W9` 在跳转后调用加载器 `L()`，并传入动画/滚动状态；相册有缓存及异步加载，但是否每次命中缓存、何时预加载，尚未逐项验证。另有相册目录页 `AlbumPage.E9` 用相同方式传集合路径、媒体路径、index，调用 `b0(PhotoPage.class, 2, ...)`。这两条代码分支支持该结论，不能覆盖全部特殊页面。

## 外部入口及实际调用者

| 入口 | 已验证的用途 / 调用证据 | 边界 |
| --- | --- | --- |
| `ACTION_VIEW` | Manifest 声明 Gallery 可导出，打开 URI；图迹显式调用已实测。文件管理器 `cw1.a/j` 根据条件构造标准 VIEW 或 vivo VIEW，`cw1.j` 为媒体列表放入 ID。 | 文件管理器经 Intent 解析，未逐次动态确认每个条件最终解析到 Gallery。 |
| `GET_CONTENT` | Manifest 注册图像/视频；`Gallery.S3 → i4` 为选择流程。 | 未确认具体设备应用实际以此 action 启动本组件；未知。 |
| `PICK` | `S3` 将其转为单选流程；相机 `ActivityStartManager.gotoGalleryPic` 等分支设 PICK 和相册包并启动。 | 相机存在条件分支；包名选择不单独证明解析出的具体 Activity。`S3` 虽记录“not supported”，仍继续调用选取流程，不可据该日志断言完全不可用。 |
| Camera `REVIEW` | Manifest 注册图片和视频 REVIEW，`S3` 按查看路径分派。 | 本次相机 APK 未命中该 action 的直接字面量；实际发送此标准 action 的应用未知。相机 `gotoGallery` 明确尝试 `com.vivo.gallery.camera.ACTION_VIEW`，失败回退 `com.vivo.gallery.ACTION_VIEW`，不能把它写成发送标准 REVIEW。 |
| vivo 私有查看 | 文件管理器 `cw1` 构造 vivo VIEW；相机 `gotoGallery` 对拍摄 URI 与 Bundle 调用 `launchGalleryReview`。 | 可见真实代码，不等于所有设备配置都会走同一分支。 |
| 相册内部 Gallery 引用 | DEX 中有 `AlbumPage.I7/C9`、拼图选择等多个 `const-class`；另有类型判断及字段访问。 | 类引用不等于启动；普通网格的 `W9/E9` 实际调用的是页面管理器。完整命中见证据，不把每个引用都声称为查看入口。 |

### 私有键的来源

相册 APK 中 `local_file_custom_flag`、`local_file_custom_id_list`、`local_file_custom_index` 的直接字符串引用均在 `Gallery.j4`：分别读取后改写为 `fileManager_Sort_Cateory`、`fileManager_sort_list_data_id`、`fileManager_Sort_Cateory_List_Position`。对这三个 APK 的直接 DEX 字符串扫描，文件管理器与相机均未命中 `local_file_custom_*`。**这三个 local 键最初由谁设计或使用：未知。** 不能根据映射推断文件管理器就是其原始生产方。

另一组 `fileManager_*` 有真实生产方：文件管理器 `BaseDiskFragmentViewHelper.a5` 在图像或视频列表条件下写 flag 和整数 ID 队列；`cw1.j` 也从文件列表取 `dataId` 构造队列，`po0.C0` 在分布式文件路径写入列表和当前位置，`n8` 也在特定分布式条件计算位置。相册 `Gallery.j4` 接收这组键；`PhotoPage.y7` 和保存状态的 `a9` 使用队列，`SlideshowPage.P3` 以及相册其他模块也引用列表键，完整命中见证据。由真实写入和转发可确认存在**文件管理器与相册之间的私有列表协作**，但不能证明协议独占该两应用、任何 local 别名的历史起源或所有分支行为相同。相册 Gallery 分支读取/转发位置键，分布式路径还有单独的 `e4` 使用；不要将普通本地分支的结论推广到分布式文件。

## 图迹外部调用与位置计算

```mermaid
flowchart TD
 A[图迹 GalleryPhotoList / NativeGalleryQueue] --> B[显式 ACTION_VIEW: URI + local ID 列表 + index]
 B --> C[Gallery.S3 / k4 / j4]
 C --> D[DataManager.j: URI 与 MIME 转内部媒体 path]
 D --> E[Bundle: item path + set path + fileManager 键]
 E --> F[StateManager 创建 PhotoPage]
 F --> G[PhotoPage.y7: 获取集合及过滤包装]
 G --> H[S2: 注入整数 ID 列表]
 H --> I[按 URI 对象 ID 在原列表查找起点]
 I --> J[PhotoDataAdapter x3: 路径 + 初始位置]
 J --> K[ly.n Q3 / N3: 查询与列表重建、异步载入]
 K --> L[后续按路径与提示重新定位]
```

当前启动器传选中 MediaStore URI、整数 ID 列表、index 和可选 `thumbnail_data`；不传 EXTRA_STREAM 或 ClipData 的逐项 URI 列表。`Gallery.j4` 转发私有键并从 URI/MIME 建立内部 path；映射失败会退出。`PhotoPage.y7` 获取集合并包装，在队列分支调用 `S2(true, list, true)`；按路径经 DataManager 获取媒体对象，然后按对象整数 ID 从输入列表头部查找首项。对象或列表为空时位置为 0，找不到时可走到列表长度；接着以媒体 path 与该位置构造 `x3`。**这一已检查的普通本地队列初始化分支没有用转发的 `local_file_custom_index` 来计算该位置**；`index-hint` 有独立默认与其他页面状态路径，不能断言所有路径忽略位置键。

`ly.n.S2` 保存列表引用；`Q3` 在其缓存数量与当前列表长度不同时按 `_id IN (...)` 查询并依输入 ID 重建，缺失项可被移除，重复或同 ID 多结果有特殊影响；数量相同时可能跳过该重建。`N3` 再按片段查询并以整数 ID 组装对象，列表本身不带照片/视频类型。`W0/J3` 对非零位置提示直接返回，对零提示按路径 ID 查找；`x3` 首次加载和后续重载的定位分支不同，后续可能按 path 重定位，不能保证成功或必然失败。详见 [IDENTITY-004](MAP-NATIVE-VIEWER-IDENTITY-004.md) 与 [IDENTITY-002](MAP-NATIVE-VIEWER-IDENTITY-002.md)。这描述可能的错位机制，不代表实际现场已证明发生过滤、缓存复用或重建错误。

## 逐项对照

| 对比项 | 原生照片网格 | 图迹外部调用 |
| --- | --- | --- |
| 列表来源 | 相册已有集合 path；网格数据加载器和 DataManager | GalleryPhotoList，跨目录自定义顺序 |
| 当前媒体 | 网格取得 `hy.n`，传其内部 path | MediaStore URI，经 URI/MIME 转内部 path，再解析对象 |
| 集合 | Bundle 传集合 path，内部 DataManager 解析及删除过滤包装；不直接传 Adapter | 私有整数 ID 列表注入集合，之后按查询结果重建 |
| 起始位置 | 网格 slot 写 `index-hint`，同时传 item path | index 被转发；所查本地队列分支按 URI 对象 ID 在输入队列查找 |
| Adapter | 新建 x3，使用解析的集合、path、hint | 新建 x3，使用注入后的集合、path、计算位置 |
| 缓存 | 同进程 DataManager/网格加载器可使用已有状态；命中率未知 | 相册进程内部也有缓存；是否复用及影响未知 |
| 异步 | x3 后续异步重载；动画和页面生命周期状态 | x3 异步重载，第三方 ID 集合可能重新查询、过滤和重定位 |

原生入口避免了将外部整数队列重新注入的这条分支，但**不证明完全没有数据刷新或集合包装**。图迹的入口存在额外的 URI 映射、整数身份退化、查询重建与提示位置交互，因此有候选错位环节；现有错图记录尚缺当时完整内部队列和加载状态，不能回答具体哪一环是根因。小队列 URI/index 不一致试验显示 URI 指向的页面位置占主导，但未独立核实内部 ID，不能推广到大队列。[现场记录](MAP-NATIVE-VIEWER-IDENTITY-004.md)。

## 方案评估和建议

| 方案 | 评估 |
| --- | --- |
| A：现有导出 Gallery，补参数 | 有设备实测价值，但私有键无稳定契约，不能保证大队列身份；index 在此分支并非直接定位。EXTRA_STREAM/ClipData 尚无证明可修复；单改键名或加参数没有证据能解决问题。 |
| B：其他导出 Activity/系统接口 | 已检查的 `SEND_MULTIPLE` 进入共享相册而非所需浏览；`QUICK_VIEW` 无匹配；普通 VIEW 可浏览相册自身集合，但标准接口没有提交任意有序集合并复用原生浏览器的已证实契约。`NewPageActivity` 等内部页未导出。不能排除尚未调查的厂商公开 SDK，但本次没有发现可用等价入口。 |
| C：Provider/Service | 已检查 Provider 有权限及导出限制；数据查询不等于将进程内集合和 Adapter 交给浏览器。没有找到供第三方传有序队列并进入同一内部页面的公开 Service/Provider 契约；不能据此声称设备不存在任何其他接口。[Provider 权限调查](provider-analysis.md)。 |
| D：保留外部入口或内置浏览 | 原生页面和 DataManager 属于相册进程，第三方不能安全直接传对象或调用非导出内部 Activity；需要可靠掌控队列时，应用内浏览可控制身份和顺序，但需要评估用户体验及成本，当前证据不足以要求重构。 |

建议保持生产实现不变，先在新的错位现场使用已有实验包保存完整类型化输入队列、选中 URI/序号并独立核对相册显示身份，结合可获取的内部只读观测，定位列表过滤、顺序和位置。待能复现和确定机制后再评估是否需要修改；不引入延时、重试或截断。当前没有理由宣称故障已修复或已找到可靠替代协议。

## 补充：文件管理器当前页面实机观察（2026-12-01）

用户已打开文件管理器“图片 → 时光轴 → 列表”。在此页面点选首个可见项目，系统 Activity 记录显示调用方 `com.android.filemanager`，以 `android.intent.action.VIEW`、`content://media/external/images/media/...`、`image/*` 启动 `com.vivo.gallery/com.android.gallery3d.app.Gallery`；Gallery 在文件管理器任务栈中，Intent 有 extras。相册无障碍节点当时显示第 1/38200 项，左滑后显示第 2/38200 项。返回列表、点选另一可见项目后，再次进入同一 Gallery，节点显示第 180/78667 项。两次节点是各自观察时的值；队列是否相同、为何总数和序号不同、是否显示正确身份，均未独立核验，不能认定错位或将两次数量差归因于任何机制。

该运行证据确认用户所指页面确实使用与图迹相同的导出 Activity 和 VIEW 入口；结合前述文件管理器源码，它是重要的真实对照。系统 Activity dump 只显示存在 extras，不暴露实际内容；此次尚不能证明该页面这两次实际传了哪组键、ID 列表内容、长度或 index，也不能仅依据浏览计数证明队列被采用。两次 MIME 为 `image/*`、URI 为 `external`；图迹按所选媒体构造 `external_primary` URI、以队列策略选择 MIME，并使用 `local_file_custom_*` 键，因此仍需按实际参数和身份逐项比较。未保存或披露照片文件名、位置、媒体 ID 或内容。

### 时光轴具体实现与再次实测

`dumpsys activity top` 确认现场激活的 Fragment 为 `ImageClassifyFragmentV2 → ImageTimeAxisFragment`。该 Fragment 创建 `ImageTimeAxisFragmentViewHelper`，它继承 `BaseLogicTabFragmentViewHelper`。静态代码显示父类 `BaseOperateFragmentViewHelper.a3` 处理打开文件的消息 170 时，先调用虚方法 `a5(intent)`，再调用 `M2(intent)`；当前页面继承的 `BaseLogicTabFragmentViewHelper.a5` 调用 `js1.s(e3(), l0, intent, A0, Z2())`。普通非分布式分支进入 `js1.r`。这是对当前页面类的静态追踪：尚未在运行中直接观测消息、函数调用或 Intent extras。

`js1.r` 对空列表、源列表大小 **大于等于 50,000**、非 `image/*` / `video/*` 直接返回；未超限的普通分支遍历传入列表，跳过标题，按 Intent 类型选择图片或视频，并保留正整数 `dataId`，按遍历顺序加入 ID 列表，同时设置 `fileManager_Sort_Cateory` 和 `fileManager_sort_list_data_id`。普通分支中该方法没有写 `fileManager_Sort_Cateory_List_Position`；另有分布式分支。`l0` 在 `t6` 用传入列表替换，ID 队列顺序与传入 `l0` 的遍历顺序一致；本次未完整确认源列表的排序查询、是否已完整加载，以及 `l0` 含多少标题项。此 50,000 门槛适用于此辅助函数的源列表长度，并非 Gallery 的队列上限，也不是本任务建议采取的截断策略。`cw1.j` 等上游在条件满足时也可能设置相同键，因此 `js1.r` 返回**不能证明 Intent 最终没有这些 extras**。证据：[时光轴关键代码](evidence/MAP-NATIVE-VIEWER-003-filemanager-timeline.txt)。

再次返回原列表后，点击与首次相同的首个项目，Activity dump 中 URI 与首次相同，而无障碍节点显示 1/78667，首次观察为 1/38200。此变化至少证明此前两次总数差异不必由点击了不同照片引起；可能涉及加载、刷新、集合或缓存状态，但不能选择其中一种作为事实。显示总数不能直接当作文件管理器传入的 ID 列表长度。设备的公开 Activity dump 仍只显示 extras 存在，没有暴露键和列表；不能断言实际启用了私有队列、未启用队列或触发了 50,000 门槛。

当前结论比先前更具体：本页确有与图迹类似的 **媒体 URI + 文件列表转 ID 队列** 的可达代码，而图迹混合照片与视频队列时，本页 `image/*` 分支会筛选图片；两者在类型、队列来源及超限条件上不能直接等同。要判断文件管理器在当前大列表究竟走哪个运行时分支，需要能读取其当次 Intent extras 的合法观测手段，或进一步获得不会改变应用状态的相册内部日志；目前尚未获得。

### 本地查询顺序与增量加载

进一步追踪当前页面的本地查询：`ImageTimeAxisPresenter.l` 设 `CategoryType.picture`、`is_time_image=true` 和初始查询限制 200；非分布式 `CategoryClassifyPresenter.b` 把该 Bundle 构造成 `gl3` 查询参数。`gl3.a` 读取 `is_time_image`，`gl3.b → d` 为该条件设置 `date_modified DESC`，没有在这个排序字符串中显式追加 `_id` 次序；`jg0.doWork` 将 `gl3.b()` 交给 `ap0.m` 执行，随后增量查询批次设为 500。`ImageTimeAxisFragmentViewHelper.L1` 能以首批替换 `l0`，也能把后续批次与现有列表合并后更新 `l0`。因此，文件管理器的时光轴数据存在分批到达的代码，且其本地查询排序字段与图迹的拍摄时间优先规则不同。查询排序、分批更新及列表转 Intent 是可见静态链路；无法从本次现场证明两次展示计数差异正由分批加载导致，也不能假定文件管理器两个启动时 `l0` 的完整内容。相同修改时间的相对顺序还取决于查询提供方及后处理，代码中的排序字符串未定义次排序。

文件管理器选择 `image/*` 会仅向 `js1.r` 生成的队列加入图片；图迹混合队列使用 `image/jpeg` 并传混合 ID。这是更具体的差异，不说明混合队列必然错误。若没有采用私有队列，`Gallery.j4` 的普通 URI 分支会调用 `DataManager.o(itemPath, type)` 选择媒体集合；实际返回哪个集合及最终显示总数需要运行时证据，不能仅凭当前 `Gallery` 页面总数推断。

相册队列风险进一步明确：`PhotoPage.y7` 先按对象 ID 在当时的列表求初始索引并构造 x3；`ly.n.N3` 可调用 `Q3`，它对保存的列表执行原位清空/重建。如果输入列表中选中项之前的条目随后被过滤，旧索引与重建后索引可能不同；`J3` 对非零提示直接返回的逻辑提供一个值得验证的候选路径。但执行时序、过滤和后续重新定位是否发生，仍没有现场证据，不能作为当前错图根因。完整方法摘录见[时光轴与相册代码证据](evidence/MAP-NATIVE-VIEWER-003-filemanager-timeline.txt)。

补充 `DataManager` 的静态解析：`hy.k` 注册 `media` authority 下 `*/images/media/#` 和 `*/video/media/#`，按 URI 的类型及整数 ID 构造内部 item path；因此本次文件管理器的 `external` URI 与图迹的 `external_primary` URI 都匹配该通配规则，但卷是否会被保留或造成跨卷歧义，不能仅凭此推断。普通 `Gallery.j4` 通过 `DataManager.o` 委托 `hy.k.e`，后者从媒体对象取 `F()`，构造 `/local/image/<F>` 或 `/local/video/<F>` 等集合路径。相册先前资料将该值与媒体目录集合相关联；这里只能确认代码使用对象字段构造路径，不能用它推定本次 78,667 项的来源或最终集合内容。

## 新实机对照：同目录短队列后打开长队列（2026-12-01）

**结果：已用受控调用重复产生与旧队列长度一致的错位；强烈支持旧媒体集合数量参与起点截断，但尚未直接读取相册内部缓存变量，不能把具体内部时序当作运行时已证实事实。** 本节更新此前仅有候选机制的判断。

从已安装实验包的 `map_cell_click` 快照恢复一条真实图片队列，2,568 个不同的主卷图片整数 ID，选中零基索引 2542；身份行仅含十进制 ID 和换行的 SHA-256 为 `837fca08304a36137741b44444eaaf4f22dea6849beb994bb63a2ce3dc6a2c7c`。完整队列保存在本机临时目录 `%TEMP%\viewer003-runtime-probe\large.json`，含用户媒体身份，不纳入仓库。实验用 `adb shell am start --eial` 给已导出 Gallery 发送真实 `ArrayList<Integer>`，不安装探针、不改相册和媒体；调用方为 **ADB shell**，不等同于图迹或文件管理器进程，因此不能排除调用身份影响。每次退出前一个 Gallery 后重新启动，检测并排除系统警告“交付给当前 top Activity”的那次无效尝试。相册进程没有刻意结束，队列操作和无障碍读取之间耗时非固定，未插入延时或重试。

| 前置操作 | 长队列入口 | 长队列目标 | 相册结果 / 身份核对 |
| --- | --- | --- | --- |
| 8 项，文件管理器键，反序、滑到第 5 项，所选图片与长队列目标同 MediaStore bucket | `local_file_custom_*`，`external_primary`，`image/jpeg` | 零基 2542 / 2568 | **8/2568**；详情 basename 与 URI 的 MediaStore basename 不同。详情 basename 在主卷图片中只有一个匹配，对应输入队列零基第 7 项。 |
| 上述结果后，直接打开同长队列 | `fileManager_*`，`external`，`image/*` | 同上 | 2543/2568，详情 basename 与目标 URI 一致。 |
| 接着直接打开同长队列 | `fileManager_*`，`external_primary`，`image/jpeg` | 同上 | 2543/2568，详情 basename 与目标 URI 一致。 |
| 接着直接打开同长队列 | `local_file_custom_*`，`external_primary`，`image/jpeg` | 同上 | 2543/2568，详情 basename 与目标 URI 一致。 |
| 再次执行相同 8 项反序并滑动前置 | `local_file_custom_*`，`external_primary`，`image/jpeg` | 同上 | **8/2568**；详情 basename 与目标 URI 不同。 |
| 同样的 8 项前置 | `fileManager_*`，`external_primary`，`image/jpeg` | 同上 | **8/2568**；详情 basename 与目标 URI 不同。 |
| 3 项：长队列前 3 项，选择第 1 项，与长队列目标同 bucket | `local_file_custom_*` | 同上 | **3/2568**；详情 basename 与输入队列第 3 项相同；再用交付的 CLI 脚本重复一次，位置仍为 3/2568。 |
| 12 项：长队列前 12 项，选择第 1 项，与长队列目标同 bucket | `local_file_custom_*` | 同上 | **12/2568**；详情 basename 与输入队列第 12 项相同。 |
| 同样 12 项前置 | `local_file_custom_*` | 零基 5 / 2568 | 6/2568；详情 basename 与目标 URI 一致。 |
| 3 项，来自另一个 MediaStore bucket，选择第 1 项 | `local_file_custom_*` | 零基 2542 / 2568 | 2543/2568；详情 basename 与目标 URI 一致。 |

除表中另有说明的两次外，URI 为 `external_primary`、MIME 为 `image/jpeg`；`local` 和 `fileManager` 组分别仅改变私有键名，并传对应的实际零基位置。旧短队列的选中照片与大队列目标的 MediaStore `bucket_id` 已只读比较；不同 bucket 的三项来自另一个相同 bucket。各次详情基名比较不是直接读取相册内部媒体 ID，除了首次错位已对主卷图片做唯一基名匹配外，其余未验证基名全局唯一。屏幕显示总数不代表完整内部队列已逐项核对，且测试仅涉及本机此一队列和状态。

另外，8 项队列在目标前插入两个未在主卷图片查询中找到的整数 ID，`local` 和 `fileManager` 键分别显示 5/8，详情 basename 与目标一致；大队列前插入两个同样 ID 的一次测试显示 2543/2568，目标 basename 一致。这些样本说明过滤能正确发生，但不能排除其他过滤情形。照片列表经 `media/external_primary/images/media` 查询验证该两 ID 没有图片行；未全量验证所有媒体类型。

### 静态代码与实验的对应关系

- `Gallery.j4 → DataManager.o → hy.k.e` 用目标媒体的 `F()` 生成本地集合路径；本实验通过 MediaStore bucket 只读比较建立同目录／跨目录对照，但**未在 vivo 内部直接读取 path 或对象引用**。
- `PhotoPage.y7` 查找输入列表中目标的原始索引，并在 `x3` 构造函数保存为初始位置；过滤包装 `ly.k.S2/k1` 委托底层集合。
- `ly.n.S2` 设置新的列表引用和第三方标志，但可见代码没有将 `K0` 缓存数量置为 -1。`ly.n.k1` 只有 `K0 == -1` 或其他状态条件时才更新数量。
- `PhotoDataAdapter` reload 先调用集合的 `k1` 得到 `info.size`，初始化分支可采用保存的初始位置，并在该位置不小于 `info.size` 时设为 `info.size - 1`。`ly.n.N3 → Q3` 可重建 ID 队列并更新数量；`J3` 对非零 hint 直接返回。

如果相同路径复用了仍持有旧计数的 `ly.n`，且上述分支和时序成立：旧长度 3/8/12 会把 2542 限制到 2/7/11；后续列表扩大后，相册可能仍显示该位置。这一**模型**与 3、8、12 和低于旧长度的目标控制实验一致，且跨 bucket 控制结果也支持集合路径关联。实际内部缓存命中、`K0`、每次 reload 的变量值和异步先后没有直接观测；其他实现状态仍可能产生相同现象。原先 5189、994、3426 项历史现场未采集前一队列状态，不能断言它们的根因就是本模型。

### CLI 复现实验

[启动及位置脚本](evidence/MAP-NATIVE-VIEWER-003-launch.ps1)只向导出的 Gallery 发送 Intent 并读取无障碍位置；需要自行提供不公开的 JSON（`ids` 数组和 `index`）。例如设置私有队列路径和 adb 路径后，依次执行 `-Step Prelude -PreludeCount 3`，观察 1/3，按系统返回退出该页，再执行 `-Step Target` 和 `-Step Position`。必须等待 Gallery 在前台并确认前一个 Activity 已退出；否则 `am` 可能只向已有 Activity 交付新 Intent，脚本会报错。脚本语法及一次 3 项前置→2568 项目标的执行均已验证。名称核验、bucket 比较与大队列摘要在本次通过单独只读 ADB 命令完成，脚本本身不读取或验证照片身份。

独立探针 APK 曾构建，但设备安装流程返回 `INSTALL_FAILED_ABORTED: User rejected permissions`；后改用系统 `am --eial`，探针没有安装。未修改图迹生产代码或 vivo APK、MediaStore 或 Provider。研究产生的本机临时队列和截图包含个人信息，不应提交或外传。
