# 待完成清单（Roadmap）

> 基线版本：**v1.8.7.8**
> 记录时间：2026-10-19（最后更新 2026-11-17）
> 说明：本文件只记录待开工的需求，做完后把对应条目的 `- [ ]` 改成 `- [x]` 并在该行末尾补上落地版本号，随后从清单里移除或折叠进 CHANGELOG。

图例：`- [ ]` 待做 / `- [x]` 已完成（末尾标注版本）

---

## 一、阅读与书架（小说 / 漫画）

- [x] **1. 漫画增加「未加入书架」提示弹窗**（v1.8.3.0）
  - 小说已有实现，位置：`ui/screens/novel/NovelReaderScreen.kt`（`showShelfPrompt`，打开阅读后询问一次）。
  - 漫画按同样逻辑在 `ui/screens/comic/ComicReaderScreen.kt` 补一份：打开漫画 → 若未收藏 → 弹窗询问「加入书架 / 暂不」。
  - 必须等收藏状态加载完成再判断（参考小说的 `shelfStateReady` 标记），否则初始 `false` 会误弹。

- [x] **2. 设置里给「未加入书架提示」加开关，小说与漫画分开**（v1.8.3.0）
  - `core/preferences/PreferencesManager.kt` 新增两个独立 key（如 `KEY_NOVEL_SHELF_PROMPT` / `KEY_COMIC_SHELF_PROMPT`），默认开启。
  - 设置页拆成两行分别控制，互不影响；关闭后对应模块不再弹窗。

- [x] **3. 书架旁边的加号图标改为中文「加载本地资源」**（v1.8.3.0）
  - 小说、漫画书架上的 `+` 图标容易被理解成「添加源 / 新建分组」。
  - 换成文字按钮「加载本地资源」，功能不变。位置：`ui/screens/bookshelf/BookShelfScreen.kt`。

- [x] **4. 恢复小说 / 漫画书籍的「长按删除」**（v1.8.3.0）
  - 长按菜单被后加的项顶掉了，删除入口丢失。
  - 恢复方式：把「删除」放回长按菜单首位，并加二次确认弹窗（删除书籍 = 同时清掉章节缓存与阅读进度）。

- [x] **5. 小说 / 漫画书架新增批量管理**（v1.8.3.0）
  - 进入多选模式：全选 / 反选 / 按分组选。
  - 批量操作至少包含：批量删除、批量移动到分组、批量清除已缓存章节。
  - 底部浮条显示「已选 N 本」，计数与操作都要走批量 DAO（不要循环单条）。

- [x] **6. 小说与漫画的分组完全分开**（v1.8.3.0）
  - 当前 `books` 表共用，`BookDao` 里的分组查询没有按 `type` 过滤，导致小说建的分组在漫画里也可见。
  - 改法：`observeGroupNames` / `setGroup` / `renameGroup` / `clearGroup` 全部带 `type` 参数（或改成分组独立表 + `type` 列）。
  - 涉及：`data/database/BookDao.kt`、`ui/screens/bookshelf/BookShelfViewModel.kt` 与 `BookShelfScreen.kt` 的分组 UI。

- [x] **31. 设置里新增「小说翻页方式」** ✅ v1.8.7.9
  - 现状：小说翻页方式**只能**在阅读页菜单里改 —— `ui/screens/novel/NovelReaderMenu.kt:693-705` 六个 chip 调 `viewModel.setPageType(...)`。设置页只有「漫画阅读 → 翻页方式」（`SettingsScreen.kt:297`，仅「上下滚动 / 左右翻页」两项），小说这边没有入口。
  - 需求：设置页「小说阅读」区块补一项，六档与阅读菜单完全一致：覆盖 / 仿真 / 滑动 / 滚动 / 上下 / 无动画（常量 `PreferencesManager.PAGE_TYPE_COVER` ~ `PAGE_TYPE_NO_ANIM`，默认 `DEFAULT_PAGE_TYPE` = 滑动）。
  - **单一数据源**：读写都走 `PreferencesManager.novelPageTypeFlow` / `setNovelPageType()`（`PreferencesManager.kt:571` / `585`），设置页与阅读菜单双向实时同步，**不要**在设置页另存一份偏好。
  - 注意：`PAGE_TYPE_SCROLL`（滚动）与 `PAGE_TYPE_VERTICAL`（上下）走的是不同渲染分支（`NovelReaderScreen.kt:351-352` 的 `isScroll` / `isVertical`），改完设置回到阅读页要按新值重建，别只在菜单里生效。
  - 涉及：`ui/screens/settings/SettingsScreen.kt`、`SettingsViewModel.kt`（新增 `novelPageType` StateFlow + setter）、`core/preferences/PreferencesManager.kt`、`ui/screens/novel/NovelReaderViewModel.kt`。

---

## 二、预加载（设置可调）

- [x] **7. 小说预加载幅度可在设置里调**（v1.8.3.0）
  - 当前小说阅读会向后预加载章节，幅度写死。
  - 设置项：「小说预加载章节数」→ 关 / 1 / 3 / 5 / 10 章，存进 `PreferencesManager`。
  - 涉及：`ui/screens/novel/NovelReaderViewModel.kt` 的预加载逻辑。

- [x] **8. 视频预加载秒数可在设置里调（边看边缓冲）** ✅ v1.8.3.0
  - 设置项「预缓存时长」：关 / 15s / 30s / 60s / 120s，控制 ExoPlayer 向后缓冲多久。
  - 实现：新增 `core/media/VideoBufferControl.kt` —— `VideoBufferOptions` 负责档位换算
    （关档仍保留 15s 最小缓冲，否则采集站慢分片会「每几秒卡一次」），
    `VideoBufferControl` 是 `LoadControl` 的转发包装，`update()` 换掉内部 `DefaultLoadControl`
    即生效（ExoPlayer 创建后没有 `setLoadControl`，不这么写就只能等下次进播放页）。
    所有委托共用一个 `DefaultAllocator`，换档时体积阈值判断不失真。
  - 播放页 `remember` 时按 `prefs.bufferSeconds` 建，偏好从 DataStore 读回后再 `update` 一次。
  - 单测 `VideoBufferOptionsTest` 覆盖四个毫秒值的 `DefaultLoadControl` 约束（给错会崩在播放页）。
  - 涉及：`core/media/VideoBufferControl.kt`（新建）、`PreferencesManager.kt`、
    `VideoPlayerViewModel.kt`、`VideoPlayerScreen.kt`、`SettingsViewModel.kt`、`SettingsScreen.kt`。

- [x] **32. 视频预缓存时长增加更多、更长的档位** ✅ v1.8.7.9
  - 现状：档位写死在 `core/media/VideoBufferControl.kt` 的 `VideoBufferOptions.CHOICES = listOf(0, 15, 30, 60, 120)`，最长 120s；设置页 `SettingsScreen.kt:585` 直接遍历它渲染，加档位会自动出现。
  - 需求：增加更长选项（建议 180 / 300 / 600，具体档位待定），并保证「更长」真的落到 ExoPlayer 上。
  - **三处必须同时改，漏一处会静默失效**：
    ① `CHOICES`（渲染来源）；
    ② `durationsMs()` 的 `when` 分支 —— 现在是 `else -> 30_000 to 120_000`，120s 以上的档位会全部按 120s 处理，等于加了个假档位；
    ③ `normalize()` 用「最近档位」兜底，新档位要能被选中，别把存量值又吸回 120。
  - 单测 `VideoBufferOptionsTest` 补新档位的四个毫秒值（`DefaultLoadControl` 对 `bufferForPlaybackMs` / `minBufferMs` 有大小约束，给错会崩在播放页）。
  - 文案要写清代价：`maxBufferMs` 直接决定往后吃多少，600s 高清一路能吃掉几百 MB 内存与流量。
  - 涉及：`core/media/VideoBufferControl.kt`、`SettingsScreen.kt`、`core/media/NextPrefetchPolicy.kt`（`bufferSeconds` 参与预取判定，0 = 关闭）、`VideoPlayerViewModel.kt:361`。

---

## 三、视频

- [x] **9. 长按快退加开关（关闭后左右长按都是快进）**（v1.8.3.0）
  - 现状：**长按**右半屏 = 3x 快进，**长按**左半屏 = 连续快退（`REWIND_STEP_MS = 1000ms` / 每 250ms 一跳）。
  - 需求是「长按快退」这一项加开关：关闭后长按左半屏也变成快进，即左右两侧长按行为一致，都是倍速快进。
  - 与双击 ±10 秒、横滑调进度无关，那些保持原样，不要一起改。
  - 实现位置：
    - 手势分发：`ui/screens/video/VideoPlayerScreen.kt:428-434` 的 `onLongPress`，当前是 `beginSpeedBoost(if (forward) 1 else -1)`；开关关闭时始终传 `1`。
    - 兜底也可放在 `ui/screens/video/VideoPlayerViewModel.kt:944` 的 `beginSpeedBoost(direction)`：`direction < 0` 时先读开关，关闭则直接走快进分支（这样即使别处传入 -1 也不会倒退）。
    - 提示文案：`VideoPlayerScreen.kt:646` 的「快进中 / 快退中」需跟着方向走。
  - 设置项放哪：与已有的「长按快进倍速」（`PreferencesManager.KEY_VIDEO_LONG_PRESS_SPEED`，设置页 `SettingsScreen.kt:295`）放同一段，命名如「长按左侧快退」，默认开启。

- [x] **10. CC 字幕之外增加 AI 字幕** ✅ v1.8.7.3（HLS 线路与模型自选补齐于 v1.8.7.4）
  - 现有外挂字幕能力在 `ui/screens/video/VideoPlayerScreen.kt` / `VideoControls.kt` / `VideoPlayerViewModel.kt`。
  - **方案已定（2026-10-20）**：本地 ASR 模型，不走云端接口（免密钥、免计费、离线可用）。
  - **已完成（2026-10-21）**：
    - 设置项「字幕识别」开关：`PreferencesManager.KEY_SUBTITLE_ASR`，默认关闭。
    - 模型按需下载：`core/model/LocalModel.kt` + `LocalModelStore.kt`，hf-mirror 直链、
      逐文件精确字节数校验、`.part` 断点续传、非 Wi-Fi 流量确认、已下载可删除。
      模型为 `csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09`（78 MB int8）。
    - 取音：`core/asr/AudioPcmExtractor.kt`，MediaExtractor + MediaCodec 边解边吐，
      按 20 秒一块回调，内存不随片长增长；重采样在块级别做，避免逐 buffer 的相位跳变。
    - 识别：`core/asr/OfflineAsrEngine.kt`（sherpa-onnx Paraformer 非流式，native 句柄加锁串行）。
    - 切条：`core/asr/SubtitleBuilder.kt`，按标点切句 + 按字数比例分时间轴，末条对齐块尾。
    - 接回播放器：生成结果落 SRT（缓存目录），走**已有外挂字幕链路**
      （`VideoPlayerViewModel.loadSubtitle` → Media3 `SubtitleConfiguration`）加载，
      与手工加载的 srt 行为完全一致，也顺带让用户能把字幕存下来。
    - 入口可见性：设置开关 **且** 模型已下载才出现（`aiSubtitleAvailable`），条件不满足时菜单里没有这一项。
    - 生成中可取消，菜单项内嵌进度条与百分比。
  - **与 CC 字幕并存**：不并存 —— 生成后覆盖当前字幕轨。手工加载的外挂字幕仍可通过
    「加载字幕」覆盖 AI 字幕，反之亦然（同一时刻只有一条文本轨）。
  - **HLS 线路已支持（v1.8.7.4）**：采集站多数是 m3u8 分片清单，`MediaExtractor` 不认分片列表
    （`UnrecognizedInputFormatException`），此前只能提示「换 mp4 线路」—— 而站里大半内容没有
    mp4 直链，等于功能对多数视频不可用。现在的做法：直链能解就直接解；判定为 m3u8 就
    **挑 BANDWIDTH 最低的变体**下载分片拼成本地文件再解（字幕只要音轨，清晰度对识别没有意义，
    挑最低码率能把下载量压到最小）。分片支持 AES-128（IV 优先取 `#EXT-X-KEY:IV=0x…`，
    缺省按 `#EXT-MEDIA-SEQUENCE` 转 16 字节大端）；`SAMPLE-AES` 直接失败，解不对出来就是噪声。
    下载阶段占进度前 40%，之后才进识别。实现在 `core/media/HlsPlaylist.kt` + `HlsDownloader.kt`。
  - **模型可自选（v1.8.7.4）**：设置页每行都有「当前使用 / 更换模型」，可切内置模型、
    从手机文件导入（多选 onnx + tokens.txt + lexicon.txt，复制进私有目录 —— SAF 的临时授权
    重启就失效，只记 URI 的表现是「今天能用、明天加载失败」）、或填仓库地址从镜像拉。
    选择持久化到 `files/models/selection.json`，引擎侧改为按 `activeDir(kind)` 取目录、
    挑体积最大的 `.onnx` 当主模型（不再写死 `model.int8.onnx`），换目录时释放旧句柄重载。
  - **静音不再凭空编内容（v1.8.7.4）**：设备上抓到的真问题 —— 1 秒全零采样被识别成「我的知道」。
    非流式 ASR 对静音输入会输出高频幻觉词，现在按 RMS 门限短路（阈值取低，避免误杀小声对白）。
  - **未做**：字幕翻译（中→日 / 中→英），需再接一个翻译模型；本版不做。
  - **未验证**：从真实 HuggingFace 仓库完整下载一个模型（要几百兆流量），目前只验到
    「文件清单解析 + 非法地址快速失败」；导入与删除路径已在设备上跑通。

- [x] **11. 视频标签整合（消除「输 A 搜 B」）** ✅ v1.8.4.0
  - 根因：采集站的 `vod_type_name` 写「动作片 / 爱情片 / 科幻片」，受控词表的规范名是
    「动作 / 恋爱 / 科幻」，两边各自成键 —— 同一类内容被切成两批，搜哪个都只出一半。
  - 实现：`TagAlias` 新增 `genreBaseOf()`，在 `canonicalOf` / `aliasesOf` / `searchTermsFor`
    三处都先剥「片 / 剧 / 電影 / 电视剧」等影视后缀再查词表。
    **只改存储侧不够**：查询侧（`aliasesOf`）不剥，搜「动作片」依然匹配不到存成「动作」的条目，
    所以三处必须同一口径。基词不在词表里的词不受影响（「卡片」「照片」「唱片」原样保留）。
  - 新增 8 个等价组：剧情 / 犯罪 / 家庭 / 灾难 / 传记 / 纪录片 / 古装 + 地区互通组
    （香港 / 台湾 / 美国 / 日本 / 泰国 / 印度 / 英国 / 法国 / 日韩 / 港台）。
  - 已知取舍：「韩国」在漫画词表里属于「韩漫」，影视地区标签因此**不过归一**
    （`VideoTagLexicon` 里 `canonicalize = false`），否则一部韩剧会被标成「韩漫」；
    搜索侧仍通 —— `aliasesOf("韩国")` 里就含「韩国」。
  - 涉及：`core/util/TagAlias.kt`、`VideoTagLexicon.kt`（新建）、`TagTagger.kt`、`TagQuerySpec.kt`。

- [x] **12. 视频标签识别要更多** ✅ v1.8.4.0
  - 最大的一块不是「加词」而是**把已有字段用起来**：`vod_area` / `vod_lang` / `vod_year` /
    `vod_actor` / `vod_director` 一直在 `extras` 里（详情页元信息行也在展示），
    却从没进过标签索引 —— 「2025 年的港片」在标签搜索里根本无从下手。
  - 新增 `core/util/VideoTagLexicon.kt`：
    - 地区归一（内地 / 大陆 / 国产 → 国产；港片 → 香港；韩剧 → 韩国…）
    - 语言归一（普通话 → 国语；粵語 → 粤语…）
    - 年代（4 位年份，1900~2100）
    - 主创：主演最多 2 个 + 导演 1 个，`未知 / 佚名 / 暂无` 这类占位词丢弃
    - 标题题材窄口径补充（只认标题、只认歧义小的词，最多 3 个，置信度 60）
  - `TagTagger` 新增影视大类：`地区` / `语言` / `年代` / `主创`；`TagQuerySpec` 同步支持
    `地区:香港`、`年代:2025`、`主创:张三`（及 region / year / actor / lang 英文别名）。
  - **分类名拆标签**（同批补做）：采集站只给一个分类字符串，而它同时表达两件事 ——
    「港剧」= 电视剧 + 香港、「日本动漫」= 日本 + 动漫。只存整串时「动漫」这个维度
    整个丢失（搜「动漫」搜不到只标了复合名的源，搜复合名也命中不了按子维度检索的结果）。新增
    `VideoTagLexicon.splitCompoundTag()`，在 `ItemTags` 里对影视生效（浏览上下文与
    `type_name` 都走），和小说 / 漫画「一部作品多个标签」口径一致。
    附带收益：「电影片」统一成「电影」，「其他片」这类兜底分类只留一级类型。
    成人向栏目名同时进 `EXPLICIT_ADULT_CANONICALS`，隐藏成人内容时整类过滤得到。
  - 未做：**系列**维度 —— 采集站没有稳定的系列字段，靠标题里的「第 N 季」猜会误伤
    （`VideoTitleKey` 明确把这类标识当内容标识、不剥离），先不碰。

- [x] **13. 视频清晰度选项（设置里可调 + 多线路择优）** ✅ v1.8.3.0
  - 设置项「默认清晰度」：自动 / 480P / 720P / 1080P / 4K（`KEY_VIDEO_QUALITY`，默认自动）。
  - **多码率源锁轨**：`collectQualityTracks()` 里按偏好取最接近的一档（等距取更高一档）；
    每集只自动锁一次（`qualityAppliedForMedia`，换集 / 换源复位），手动改过的不再被覆盖。
  - **记忆**：播放器里手动选清晰度写回同一设置当全局记忆（`setVideoQuality(height)`），
    「自动」则清零 —— 下次播放直接按这档起播。按源分别记忆暂未做（需要额外的按 key 表，
    和 `VideoLineMemory` 同构，等有人真觉得全局不够用再说）。
  - **多线路择优**：新增 `core/util/VideoQualityTag.kt` —— 从线路名认 `4K` / `2160P` / `UHD` /
    `1080P` / `FHD` / `BD` / `蓝光` / `超清` / `720P` / `高清` / `480P` / `标清` / `流畅`
    （高档优先匹配，拉丁词带词边界，避免 `bd` 撞 `abd`）；`sortIndices()` 只给**下标顺序**，
    不改原列表（线路下标牵着换源与记忆）。`loadLines()` 里按偏好稳定排序，
    换源列表用 `VideoQualityTag.labelOf()` 画角标。
  - 单测 `VideoQualityTagTest`：高档优先、词边界、自动档不排序、同档保序、等距取更高。
  - 涉及：`core/util/VideoQualityTag.kt`（新建）、`PreferencesManager.kt`、
    `VideoPlayerViewModel.kt`、`VideoControls.kt`、`SettingsViewModel.kt`、`SettingsScreen.kt`。

- [x] **28. 视频标签整合多个标签（对齐小说 / 漫画口径，消除同义词分裂）** ✅ v1.8.7.0
  - 现状：小说 / 漫画在 `core/util/ItemTags.kt` 的 `of()` 里走文本富化
    （`FanworkTags` + `ComicTagLexicon`，词表 = `ComicGenres`/`NovelGenres` +
    `TagAlias.GROUPS` 96 组同义译名），一部作品能拿到多个规范名标签；
    视频侧 `ItemTags.of()` **显式跳过**文本富化（v1.7.9.0 判断影视简介是剧情复述、噪声大），
    只靠 `VideoTagLexicon`（地区 / 语言 / 年代 / 主创 / 复合词拆分 / 标题窄口径补充）+
    `TagAlias.canonicalOf` —— 采集站 `vod_type_name` 里大量同义写法各写各的
    没有归并源，同一维度散成多个标签、单部作品的标签数量也明显少于小说 / 漫画。
  - 需求：把视频做成和小说 / 漫画一致的「多标签整合」：
    - 题材同义词归并：补一张影视题材同义词表（扩 `TagAlias.GROUPS` 或给
      `VideoTagLexicon` 加题材等价组），覆盖 `vod_type_name` 常见同义写法，
      统一归一到规范名；**查询侧 `aliasesOf` 必须同口径**（#11 教训：只改存储侧不改查询侧仍搜不到）。
    - 复合词拆分维持 `splitCompoundTag`（#12 已做，勿重复）；
      一部视频除 `type_name` 外评估是否从标题窄口径补题材（沿用现有
      `MAX_TITLE_GENRES` / 歧义小词口径）或纳入 `vod_class` 等额外字段。
  - 涉及：`core/util/ItemTags.kt`、`VideoTagLexicon.kt`、`TagAlias.kt`、`TagTagger.kt`、`TagQuerySpec.kt`。
  - 落地（v1.8.7.0）：① `TagAlias.GROUPS` 新增 / 扩充约 20 组影视题材同义词
    （综艺 / 真人秀 / 脱口秀 / 歌舞 / 青春 / 文艺 / 演唱会 / 选秀 等），
    查询侧 `aliasesOf` 天然同口径；② `VideoTagLexicon.splitCompoundTag` 扩成七级解析
    （一级类型 → 噪声过滤 → 登记别名 → 地区前缀 → 噪声后缀 → 全串覆盖分词 → 兜底归一），
    显式分隔符先切段且片号类标识不切，认不出的整串保留不硬拆；
    大洲分区名（如 `asia`）进 `REGION_PREFIXES`，归地区大类而非题材；
    ③ `ItemTags.kt` 增加 `EXTRAS_CLASS`，`MacCmsParser` 把 `vod_class` 写进 extras，
    第二分类名一并参与拆分；④ 新增 17 条 `VideoTagExpansionTest`（用例全部取真实
    `vod_type_name`），影视四类测试共 66 条、全量 925 条单测通过。
    已知遗留：VIDEO 的「作者」大类被片号 / 厂牌名污染、「作品」大类
    被标题污染，需单独提待办。

- [x] **33. 修：关闭「横屏上下滑切集」后，横屏竖滑调不了亮度 / 音量** ✅ v1.8.7.9
  - 现象：设置里关掉「横屏上下滑切集」，横屏全屏时竖滑既没切集、也没调亮度 / 音量，整条竖向手势像废了。
  - **根因已定位**：`ui/screens/video/VideoPlayerScreen.kt:489` 的判断是
    `if (currentIsLandscapeFullscreen && currentVerticalSwipeSwitch)`。开关一关就走 `else`（535-556 行），
    而那个 `else` 是 v1.6.0.0「竖屏也上下滑切集」的逻辑，**无条件把竖滑吃掉去切上下集，完全不处理亮度 / 音量**。
    所以手势没丢，是被另一套切集逻辑顶掉了。
  - 反证：设置项自己的副标题写着「关闭后恢复亮度 / 音量手势」（`SettingsScreen.kt:554`），实际代码没有这条路径。
  - 期望：横屏全屏 + 开关关闭时，竖滑按起始位置三分区 —— 左 1/3 亮度、右 1/3 音量，中间 1/3 不切集（保持不动作）。
  - 改法：把第 489 行的复合条件拆成两层 —— ① 是否横屏全屏（决定走三分区）；② 开关是否开启（只决定中间 1/3 是切集还是什么都不做）。分区内亮度 / 音量那段（492-512 行）与开关无关，应无条件生效。
  - **别顺手改竖屏**：竖屏 / 窗口态上下滑切集是 v1.6.0.0 的既定行为（竖屏短剧靠它），本次只动横屏全屏。
  - 涉及：`VideoPlayerScreen.kt`（`detectDragGestures` 的 `onDrag`）、`PreferencesManager.videoVerticalSwipeSwitchFlow`（855 行）、`SettingsScreen.kt` 该项文案。

- [x] **39. 修：预缓存调到较长档位后「经常性加载失败」** ✅ v1.8.8.2
  - 现象：把视频预缓存时长改到 10 分钟档后，播放频繁报「播放出错」并反复重试，同一集有时重进能放、有时一直不行；短档位（关闭 / 15s / 30s）几乎不出现。
  - **根因已定位（两次真机栈指向同一处）**：`VideoBufferControl.update()` 会在播放器**已经 prepared 之后**换上一个全新的 `DefaultLoadControl` —— 预缓存时长是异步从 DataStore 读回来的，`LaunchedEffect(prefs.bufferSeconds)` 必然晚于建播放器。而 `DefaultLoadControl` 是**有状态**的：没收到 `onPrepared` / `onTracksSelected` 之前内部 `trackGroups` 仍是 null，`shouldContinueLoading` 会撞 media3 的非空断言 → `NullPointerException` 抛到 `ExoPlayerImplInternal` → 用户侧只有 `ExoPlaybackException: Unexpected runtime error` + 反复重试。栈：`Assertions.checkNotNull` → `DefaultLoadControl.shouldContinueLoading:383` → `VideoBufferControl.shouldContinueLoading`（另一条栈落在 `onTracksSelected:346`，同一根因）。
    长档位更容易撞上：`minBufferMs` 抬到 90s 后加载器长时间停在「继续加载」分支，判定被调用次数多得多。
  - 期望：缓冲策略这一层**绝不能把异常抛回播放内核**；换委托时必须把播放器已经发生的生命周期事件补到新委托上。
  - 改法（三层）：① `onPrepared` / `onTracksSelected` 各存一个 `replay` lambda，`update()` 里先在新委托上重放（`onPrepared` 在前）再让 `delegate = fresh` 生效；② `shouldContinueLoading` / `shouldStartPlayback` 包 `runCatching`，失败时按本类自己的档位算兜底答案（缓冲量没到上限就继续加载 / 攒够起播量就开播），只记 W 日志；③ `onTracksSelected` 入参空值退化 `TrackGroupArray.EMPTY` 并吞异常。
  - 涉及：`core/media/VideoBufferControl.kt`。
  - 验证：`logcat` 里应只出现 `VideoBuffer … 兜底` / `… 忽略` 的 W 日志，不再有 `Playback error` / `Unexpected runtime error`；10min 档连续播放 / 切集不再报错。

- [x] **41. 修：顶栏「纯白」把状态栏整条盖住看不清（全局）** ✅ v1.8.8.2
  - 现象：视频播放页（窗口态）顶部一条纯白，状态栏的时钟 / 电量完全看不见；其他页面在不同主题组合下也有类似情况。
  - **根因已定位**：`MainActivity` 的 `enableEdgeToEdge()` 是按**系统**深色模式决定状态栏图标黑白的（`ui_night_mode=2` 时给白色图标），而本应用的主题是用户设置项（默认浅色）。「系统深色 + 应用浅色」→ 白色图标压在白色页面上 = 整条状态栏消失。播放页更明显：全屏时 `hide(systemBars)`、退出只 `show()` 不还原图标明暗，白色图标会被带回窗口态。
  - 判据改成**按背景色的感知明度**，而不是按系统设置或主题：`Color.luminance() > 0.5` → 深色图标。
  - 落地：新增 `ui/theme/SystemBars.kt`（`applySystemBarIcons` / `Color.prefersDarkSystemBarIcons` / `SystemBarIconsOn`），并在四处接入 ——
    ① `MainActivity`：`LaunchedEffect(darkTheme)` 里按应用主题设一次，覆盖 `enableEdgeToEdge()` 的默认；
    ② `VideoPlayerScreen`：全屏 → 白色图标，窗口态 → 按 `LocalAppDarkTheme`；`onDispose` 还原，避免带出到上一页；
    ③ `NovelReaderScreen`：跟随纸张色（白天模式也能选「藏蓝」这类深底配色，只按主题判断会错）；
    ④ `ComicReaderScreen`：整屏纯黑 → 白色图标。
  - `Theme.kt` 新增 `LocalAppDarkTheme`：主题是用户设置项，任何「判断当前是不是深色」的代码都该读它，不要读 `isSystemInDarkTheme()`。
  - 涉及：`ui/theme/SystemBars.kt`（新增）、`ui/theme/Theme.kt`、`MainActivity.kt`、`ui/screens/video/VideoPlayerScreen.kt`、`ui/screens/novel/NovelReaderScreen.kt`、`ui/screens/comic/ComicReaderScreen.kt`。

---

## 四、搜索

- [x] **14. 搜索结果长按加入书架（可在设置里开关）** ✅ v1.8.3.0
  - 小说 / 漫画 / 视频三个搜索页共用 `ui/components/GroupedSearchResults.kt`，在此统一加长按手势。
  - 长按 → 菜单「加入书架」；行为与点击默认进阅读页区分开。
  - 设置项开关，默认开启。
  - 实现：`MediaItemCard` / `GroupCard` 改用 `combinedClickable`（长按带震动反馈），长按弹 `SearchResultActionSheet`（标题 + 加入书架/移出书架 + 阅读/播放 + 查看详情 + 展开 N 个源换源），菜单只列当前页实际支持的动作；视频文案走「加入收藏」。开关 `PreferencesManager.KEY_SEARCH_LONG_PRESS_SHELF`（`search_long_press_shelf`，默认 true），三个 VM 各自暴露 `longPressShelfEnabled`，设置页「搜索」区块可关。

- [x] **15. 搜索结果在「阅读」按钮旁新增收藏按钮** ✅ v1.8.3.0
  - 每条结果行内在「阅读」旁加一个收藏（心形/星形）图标，已收藏时高亮。
  - 同样落在 `GroupedSearchResults.kt`，一处改动三页生效。
  - 实现：漫画 / 视频搜索 VM 补 `bookRepository` + `shelfKeys` + `toggleShelf`（`AppNavHost` 注入 `it.bookRepository`）；收藏图标除展开行外，**折叠的聚合卡片右侧也补了一个**（结果默认都是折叠态，只放展开行等于默认看不见）。

- [x] **26. 搜索结果展示方式：宫格 / 列表可切换（视频 / 漫画 / 小说 / 订阅）** ✅ v1.8.6.0
  - 设置里给四个模块（视频、漫画、小说、订阅）各加一个「搜索结果展示」选项：宫格模式 / 列表模式，
    偏好存 `PreferencesManager.kt`（每模块独立 key，如 `KEY_SEARCH_LAYOUT_NOVEL` 等），默认列表（保持现状）。
  - 搜索页加切换小图标：`NovelSearchScreen.kt` / `ComicSearchScreen.kt` / `VideoSearchScreen.kt`
    顶栏（返回按钮旁）放宫格/列表切换图标（如 `Icons.Filled.GridView` / `ViewList`），点击即时切换并写回设置。
  - 订阅（`RssScreen.kt`）的期刊检索结果面板同样支持两种展示，切换图标放期刊面板顶栏。
  - 列表模式沿用现有 `ui/components/GroupedSearchResults.kt` 的折叠聚合逻辑；
    宫格模式需实现对应的网格布局（注意聚合卡片「N 个源」展开/收起始在列表态，宫格态要有等价交互）。
  - 四个 VM 各自暴露 `searchLayout`（StateFlow），与设置页改动实时同步。
  - 实现（v1.8.6.0）：偏好 `KEY_SEARCH_LAYOUT_NOVEL/COMIC/VIDEO/RSS`（默认 false = 列表），
    `PreferencesManager` 暴露 `searchGrid*Flow` + `setSearchGrid*`；三个搜索页顶栏加宫格/列表切换图标，
    设置页「搜索」区加四个开关行（各模块独立记忆）。
    `GroupedSearchResults.kt` 新增宫格态：`GridResults`（两列 `LazyVerticalGrid`）+ `GridResultCell`
    （封面 0.72 比例、多源徽标、收藏角标）+ `GridSourceSheet`（宫格撑不开就地展开，多源组点击弹换源面板，
    语义与列表态展开一致）。订阅侧 `JournalSubscribeDialog` 加同一套切换（宫格卡片 `JournalGridCell`）。

- [x] **27. 标签搜索输入提示词（本地已有标签自动提示）** ✅ v1.8.6.0
  - 现状：`ui/screens/tag/TagSearchScreen.kt` 只有一个标签输入框（`query`，回车 `addTag`）+ 热门推荐 chip；输入时无本地标签提示，只能凭记忆盲打。
  - 需求：输入框聚焦并输入时，基于**本地已有标签**弹出提示词列表（前缀优先 / 包含匹配，同口径按覆盖源数排序）。
  - 点击提示词直接 `addTag`；多标签空格组合场景下只提示当前正在输的那一个词。
  - 提示数据全部本地：复用 VM 已有的 `allTags`（`TagIndexRepository` 标签池按 Type 区分），不引网络请求。
  - 小说 / 漫画 / 视频三个类型各自生效（页面按 `type` 打开天然隔离，无需额外偏好 key）。
  - 涉及：`TagSearchScreen.kt`、`TagSearchViewModel.kt`（新增 `suggestions` StateFlow）。
  - 实现（v1.8.6.0）：`core/util/TagSuggestions.kt` 纯函数（`currentWord` / `of` / `applyToQuery` / `matchScore`）
    + `TagSuggestionsTest` 15 个用例。`TagSearchViewModel` 在 `setQuery` 时用按覆盖源数倒序的标签池计算提示，
    `TagSearchScreen` 用 `DropdownMenu`（最高 264dp）浮层展示，点选走 `applyToQuery` 原地替换最后一段
    （`-` 排除与 `题材:` 前缀原样保留），不追加成新条件。
    排序：匹配类型（前缀 < 包含）→ 补全量更短 → 池内顺序（覆盖源数）。
    过滤：空格分段里已写进查询的条件整族屏蔽；正在输入的词本身是完整标签时也屏蔽同根词
    （避免打完「热血」还满屏「热血漫画」）。

- [x] **34. 漫画标签搜索加载巨慢（宽标签），改成真正的流式上屏** ✅ v1.8.8.0
  - 现象：漫画里搜 `WIDE_COMIC_SEARCH_TAGS` 那两个宽标签（`TagSearchViewModel.kt:1540`）要等几乎全部源返回才出东西，用户只能干等。
  - 现状链路：这两个标签命中后走 `searchCompound()`（1266 行起）—— 它必须先把两个标签**各自所有源、所有入口的并集**取完，再按标题求交，交集本质上是「等最慢的那个源」。`strictIntersection()` 虽然接了 `onPartial`，但求交前的并集没攒齐就没有可上屏的内容。
  - 拖慢的量化点：单请求硬超时 `SEARCH_REQUEST_TIMEOUT_MS = 8_000`（1573 行）、并发 `WIDE_COMPOUND_CONCURRENCY = 32`（1553 行）、每源入口上限 `MAX_URLS_PER_SOURCE = 2`（1585 行）。源一多，整轮就是「一批 8 秒」叠加。
  - 需求：像单标签搜索那样**一边出东西一边加载**。可选做法（按性价比排序）：
    ① 并集阶段就流式 —— 某个源返回就立刻把它与另一标签**当前已有集合**求交，有交集马上上屏，后续源回来再增量补（结果单调增加）；
    ② 首屏优先 —— 先只打「真分类入口」的源（`isSearchEntry` 为 false 的那批），拿到一定量先显示，纯关键词入口后补；
    ③ 首轮超时收紧（如首轮 4s 先上屏，慢源放后台补），别让首屏等满 8s。
  - 验收：首屏结果 2~3 秒内出现，最终条数不少于现在的全量结果。
  - 涉及：`TagSearchViewModel.kt`（`searchCompound` / `strictIntersection` / `searchOneTag` 的 `onPartial`）、`TagSearchScreen.kt` 的 loading 态（「正在搜索」不要盖住已经出来的结果）。

- [x] **35. 修：视频标签搜索翻到第二页就没了** ✅ v1.8.8.0
  - 现象：第一页有结果，触底加载第二页后 `hasMore` 直接变 false，再也翻不动。
  - 现状链路：`loadMore()`（`TagSearchViewModel.kt:654`）在「整页新增 0 条」时把 `_hasMore` 置 false（686-695 行）；`preloadNextPages()`（718 行）同样（742-748 行）。也就是**只要第二页返回的全是已有条目，就判定为到底**。
  - 为什么视频特别容易踩：视频源站分类页翻页常有两种毛病 —— ① 页码参数名不对（有的吃 `pg` / `pageNo`），传 2 等于又要了一次第 1 页；② 部分源忽略页码直接回全站列表，第二页与第一页高度重合。两种都会「整页 0 新增」→ 立即停。
  - 排查顺序：
    ① 打开 `TagSearch` 日志（`第 $page 页取回 N 条，新增 M 条`，696 行），先分清第二页是「取回 0 条」还是「取回 N 条但新增 0」；
    ② 若「取回 0 条」→ 源侧翻页参数没生效，查 `ContentRepositoryImpl.explore(sourceId, url, page)`（593 行）→ `SourceAdapter.explore(url, page)`（`domain/model/SourceAdapter.kt:104`）→ 各视频源实现；
    ③ 若「新增 0」→ 源在重复返回，别直接当成「到底」：同一源连续空页计数到 N 次才停，或者干脆允许继续硬翻（配合 v1.8.7.8 已加的「继续往下翻」）。
  - 期望：第二、第三页能正常出内容；确实到底时页脚仍按 v1.8.7.8 的方式说明停在第几页。
  - 附注：`SINGLE_TAG_PAGES` / `COMBINED_SEARCH_PAGES`（1559 / 1562 行）在改成按需翻页后已成**死代码**，顺手清掉或复用。
  - 涉及：`TagSearchViewModel.kt`、`ContentRepositoryImpl.explore()`、视频源 adapter 的 `explore` 实现。

- [x] **36. 修：视频标签搜索出一堆完全不相关的视频** ✅ v1.8.8.0
  - 现象：搜一个成人向题材标签（`TagAlias.isExplicitAdultIntent` 判定为成人意图的那类），回来一堆儿童动画和无关电影。
  - 根因方向：视频源站对不认识的分类**不报错，直接回全站或近义分类**，所以「该源有这个分类页」本身不可信；而当前只有「纯关键词入口」才过相关性过滤（`search()` 的 `searchOnlyResult` 判断 + `filterByGroupKeywords`，1010 行附近 / 1419 行），**真分类入口的结果一律直接上屏、不做任何校验**。
  - 另一种可能：`TagAlias.searchTermsFor(tag)` 的别名组里混进了过宽的词，或 `TagQuery.normalizeTitle` 归一化后按标题求交把同名不同作并了进来。
  - 排查顺序：
    ① 打日志记录每条结果的来源入口 URL + 该源分类名，先确认是「分类页本身回全站」还是「别名组太宽」；
    ② 对分类入口结果也加一层**弱相关性校验**：分类名 / `vod_class` / 标题 至少命中一个别名写法，或该源分类名与查询标签归一化后一致；不命中就丢弃并计数（日志里给出「源 X 的分类页 Y 与标签不相关」）；
    ③ 给视频标签搜索引入「分类页置信度」—— 分类名与标签完全一致才算强命中，模糊匹配降权或单列，别混在正结果里。
  - **不要一刀切回退成标题过滤**：这类题材标签本来就不写进标题，纯标题过滤会把正确结果也删光（1.8.1.2 之前的坑）。
  - 涉及：`TagSearchViewModel.kt`（`searchOnlyResult` / `filterByGroupKeywords`）、`core/util/TagAlias.kt`（`searchTermsFor` / `isExplicitAdultIntent`）、`VideoTagLexicon.kt`、`source/moontv/MacCmsParser.kt`（`vod_class` 写入）。

- [x] **37. 重点排查：视频搜索结果太少（1.8.1.0 时能搜很多）** ✅ v1.8.8.0
  - 现象：同一关键词，现在视频搜索出来的条数明显比 1.8.1.0 少。
  - **第一步先分清对象**：是「关键词搜索」变少，还是「标签搜索」变少（本次提的两条都涉及，需实测 + 日志确认后再动代码）。
  - 已知的硬性收缩点（按嫌疑排序）：
    ① **关键词搜索只发一页**：`VideoSearchViewModel.search()` → `contentRepository.searchWithProgress(type, keyword, page = 1, ...)`，全链路没有「加载更多」也没有翻页入口，每个源只贡献第 1 页那 20~40 条。对比标签搜索有 `loadMore` + 预取 3 页。
    ② **成人源默认根本不搜**：`ContentRepositoryImpl.searchWithProgress()` 在 `hideAdult = true` 时**连请求都不发**给成人源（`effectiveAdapters`，117-125 行），而视频站里成人源占比很高。若 1.8.1.0 时该开关只是「沉底」不「跳过」，条数就会断崖式下跌。
    ③ **按源筛选残留**：`sourceIds = _selectedSourceIds.value.takeIf { it.isNotEmpty() }`，筛选器里若残留上次选中的少数源，搜索范围会一直很小且界面看不出原因。
    ④ **聚合折叠**：`GroupedSearchResults.kt` 会把同名作品折叠成一条（「N 个源」），看起来条数变少 —— 要区分「折叠」与「真的没搜到」。
    ⑤ 标签侧保守参数：`MAX_URLS_PER_SOURCE = 2`、`PRELOAD_PAGES = 3`、单请求 8s 超时，任一项都比 1.8.1.0 更保守，慢源会被直接判空。
  - 排查方法：同一关键词在同一台机器上对比 v1.8.1.0 与当前版本的日志 —— 每源请求数、返回条数、超时数、被成人开关跳过的源数、被去重/相关性过滤删掉的条数，先定位是哪一层在丢量，再改。
  - 期望：视频关键词搜索支持翻页 / 加载更多；隐藏成人时至少给一句「因设置跳过 N 个源」，别让用户以为是搜不到。
  - 涉及：`ui/screens/video/VideoSearchViewModel.kt`、`VideoSearchScreen.kt`、`data/repository/ContentRepositoryImpl.kt`（`search` / `searchWithProgress`）、`PreferencesManager.hideAdultFlow`；若确认是标签侧，则回到 #35 / #36 的链路。

- [x] **40. 扩充成人向动画题材标签的别名写法** ✅ v1.8.8.2
  - 需求：这类题材在各站的写法极不统一（简繁差异、带不带「动漫 / 动画 / 漫画」后缀、站方简称），用户按其中一种写法搜索时，只能打到恰好收录了那一种写法的源，其余源明明有同类内容却整个不参与。
  - 改法：把用户反馈的一批站方常用写法（简繁双语 + 常见简称）补进 `TagAlias.GROUPS` 的对应分组，任选一种写法搜索都能覆盖到全部相关源。分组本身已由 `searchTermsFor` 按语系挑代表（`MAX_SEARCH_TERMS_PER_SOURCE = 3`），不会因为词条变多而把请求数打上去。
  - 注意：**词表是功能所需，不受对外文案红线约束**（红线只约束 CHANGELOG / 应用内更新日志 / Release 说明这类给人看的文字）。
  - 涉及：`core/util/TagAlias.kt`（`GROUPS` 中该题材分组）。
  - 后续：若实测仍覆盖不全，按「用户反馈一批 → 补一批」迭代，不必一次穷举。

- [x] **42. 标签搜索按「召回 / 判定分离」重构：去掉打补丁式的取舍逻辑** ✅ v1.8.9.1
  - 背景：v1.8.8.x 一路在旧链路上加补丁（死源表、每源入口上限、整轮标题过滤、「全是分级词就跳过过滤」特判、组合关键词直搜特判），补丁之间互相打架 —— 一个源认不出某种写法就被整轮拉黑、超时被当成「没结果」、慢源被当成「不匹配」，表现出来就是「结果越搜越少」。
  - **四条铁律（改这条链路之前先读）**：
    1. **超时 = 未知，不是无结果** —— 召回层必须用 `RecallOutcome` 区分 `SUCCESS / EMPTY / TIMEOUT / ERROR / SKIPPED`，禁止再用 `emptyList()` 表示一切；
    2. **慢 ≠ 不匹配** —— 慢源只影响排序，不影响取舍；`SourceHealth` 只调顺序，绝不跳过；
    3. **首包与全量解耦** —— 每批回来就推界面，软截止（4s）先推一版空快照，别让用户对着转圈等最慢的源；
    4. **「全部出现」由任务终态判定** —— `pending` 归零即 done，不看结果是否稳定（后者在慢源上会误判）。
  - 落地：
    - 新增 `core/search/RecallModels.kt`（`RecallOutcome` / `EntryKind` / `RecallTask` / `RecallResponse` / `RecallBatch` / `RecallResult`）；
    - 新增 `core/search/TagRecallScheduler.kt`：近义词按 `termPriority` 排序 → 每批 4 个 → 滑动窗口（总并发 / 批大小）→ 双重限流（全局池 + 每源 2 个）→ 软截止 4s / 硬截止 30s → 收敛早停（连续 3 批新增 < 2 就停发长尾）；
    - 新增 `core/search/SlowSourceCache.kt`：慢源结果缓存（15 分钟、只缓存非空）+ `SourceHealth` 健康度（超时率 ≥ 0.5 且样本 ≥ 3 视为慢源，**只排后不跳过**）；
    - 新增 `core/util/TagVerdict.kt`：三态判定（`MATCHED` / `MISMATCHED` / `UNKNOWN`）+ `TagResultPolicy`（unknown 排在 matched 之后但不丢；不足 20 条自动把不匹配项兜底补回）；
    - `TagSearchViewModel`：删掉 `deadSources` / `sourceLocks` / `permitFor` / `searchOneTag` / `filterByGroupKeywords` / `isSearchEntry` / `limitEntriesPerSource` / `fetchGrid` / `searchCombinedKeyword` / `exploreTagEntry` / `searchOnlyResult` / `MAX_URLS_PER_SOURCE` / 组合关键词缓存与 Venera 独立额度；入口改带 `term` + `termPriority` + `kind`；翻页与首屏共用 `recallEntries`；
    - `TagSearchScreen`：按 `SearchPhase`（`STREAMING` / `DONE_COMPLETE` / `DONE_PARTIAL`）区分「仍在收集」与「N 个源未返回，结果可能不全」。
  - 附带修正：成人源沉底改到排序之后（否则 `TagResultPolicy.rank` 会按命中数重排把沉底作废）；流式上屏改为与本地索引结果合并（原来直接覆盖，看着像「越搜越少」）。
  - 测试：`TagVerdictTest`（11 例，锁三态判定与兜底）、`TagRecallSchedulerTest`（8 例，锁四条铁律）。
  - 涉及：`core/search/*`、`core/util/TagVerdict.kt`、`ui/screens/tag/TagSearchViewModel.kt`、`ui/screens/tag/TagSearchScreen.kt`。

- [x] **43. 修：标签搜索「点结果进不去详情页」+「一堆无关内容」** ✅ v1.8.9.2
  - 现象（v1.8.9.1 真机反馈）：① 点搜索结果一直转圈，`logcat` 只有 `W VeneraEngine: call(op=info) 超时（实际 30008ms）`；② 搜分级 / 属性类标签时混进大量一般向作品。
  - 根因一（进不去）：`VeneraEngine.isInteractive` 把 `search` 也算成交互操作。标签搜索一次要打几十个源，`interactiveGate`（12）全被召回占住、每个还能挂满 `CALL_TIMEOUT_MS`(30s)，用户点开详情页触发的 `info` 既抢不到许可又要排在长尾后面。
    - 修法：`RequestBudget` 新增 `background` 字段；`TagSearchViewModel.executeRecall` 置 `background = true`；`VeneraEngine.callOnce` 据此走 `backgroundGate`，并改用 `BACKGROUND_CALL_TIMEOUT_MS`(15s)。交互请求从此永远有位置。
  - 根因二（无关内容）：`TagContext.verdict` 对分级词一律返回 `UNKNOWN`（"标题不写不代表没有"），而 `UNKNOWN` 被 `TagResultPolicy` 视为"没被否证"予以保留 —— 一般向源返回的无关作品于是整批留在列表里。
    - 修法：`verdict` 增加 `adultSource` 参数，第 4 条规则改为 `isExplicitAdult && adultSource`；`rankByVerdict` 用 `item.sourceId in adultSourceIds` 传入。一般向源的分级词搜索直接判 `MISMATCHED`，确凿结果 ≥ 20 时整批不显示。
    - 兜底：`adultSourceIds` 为空（源表没拿到）时不启用该收紧，避免把分级词搜索一刀切成空页。
  - 顺带（按上游源仓库核对 Venera 源搜索契约，用户 2026-10-27 要求"参照上游改 venera 源部分"）：
    - 实测 `venera-configs` 多个源，`search.load` 的真实签名是 `(keyword, options, page)`、`loadNext` 是 `(keyword, options, next)`，**options 在第 2 位**；上游 Dart 侧 `SearchFunction` typedef 写的 `(keyword, page, options)` 是桥接层内部签名，不能拿来对齐 JS 源。`runtime.js` 的 `case 'search'` 按此加注释锁定，防止后人照 typedef 改错。
    - 返回值兼容 `{comics, maxPage}` / 裸数组 / `{data}` 三种形态。
    - 新增 `NEXT_CHAINS` 游标链缓存（LRU 64）：`loadNext` 型源的第 N 页 token 需从首页顺走 N-1 次，缓存后翻页只补走新增段（原来第 2 页起直接返回空）。
  - 测试：`TagVerdictTest` 增至 16 例（新增"一般向源上的分级词搜索不会把无关作品留成未知"、"一般向源的分级词命中不给分类页证据"）。
  - 涉及：`core/network/RequestBudget.kt`、`source/venera/VeneraEngine.kt`、`assets/venera/runtime.js`、`core/util/TagVerdict.kt`、`ui/screens/tag/TagSearchViewModel.kt`、`test/TagVerdictTest.kt`。

- [x] **44. 修：Venera 源点进去一直转圈（`call(op=info) 超时 30009ms`）** ✅ v1.8.9.4（**未根治，见 #45**）
  - 现象：真机点开 Venera 源作品，详情页转圈到超时；日志只有 `W VeneraEngine: call(op=info) 超时（实际 30009ms）`，且同源 `call(op=ping) 超时（15003ms）`。
  - 已查明的四个缺陷（逐个修掉）：
    1. **`init()` 没有上界**（`runtime.js` `ensureSource`）：部分源在 init 里拉域名表 / 登录态，站点挂住时这个 Promise 永不结；而 `doCall` 第一行就是 `await ensureSource(key)`，于是**详情、目录、正文全部被一个卡死的 init 拖住**。修法：`Promise.race` + `INIT_TIMEOUT_MS`(12s)，到点继续执行并记一条 warning。
    2. **详情重复加载**：详情页先 `info` 再 `chapters`，而 `chapters` 只在 `info` 已完成时才命中 `INFO_CACHE`；并发或缓存被清时会把同一个 `loadInfo` 跑两遍。修法：`loadInfoShared()` 用 `INFO_INFLIGHT` 共享同一个 Promise，`INFO_CACHE` 加 64 条上限，失败时也摘掉 inflight。
    3. **`defaultOptions` 返回 `null`**：空选项组塞 `null`，源里 `options[0].type` 这类写法直接抛 `Cannot read properties of undefined (reading 'type')`（真机日志里出现过，整次 search 失败）。修法：改推空串。
    4. **后台不主动让路**：只调小召回并发不够，已排队的请求照样挤在共享 JS 线程前面。修法：`VeneraEngine.interactiveInFlight` 计数，后台调用看到 >0 就暂停投放新请求（上界 `YIELD_TO_INTERACTIVE_MS`=3s），用户离开后继续。
  - 诊断：`runtime.js` 里加了 `PROBE` 探针（`info-init` / `info-load` 耗时），`VeneraEngine` 的 `log` 桥对含 `PROBE` 的消息原样输出到 `VeneraProbe` tag；**定位完成后要摘掉**。
  - 涉及：`assets/venera/runtime.js`、`source/venera/VeneraEngine.kt`。
  - **复盘（2026-10-28）**：缺陷 1 的修法是错的 —— `Promise.race` + `INIT_TIMEOUT_MS` 把 init **判成了完成**，源停在半初始化状态，`loadInfo` 里 `this.apiDomains[0]` 立刻抛 `Cannot read properties of undefined (reading '0')`。真正的根因是下面 #45 的第 1 条。

- [x] **45. 修：Venera 源「点进去一直转圈」的真正根因（自愈逻辑把源永久钉死在同步桥）** ✅ v1.8.9.5
  - 现象：真机点开 Venera 源作品一直转圈；探针显示 `PROBE info-init 0ms` 紧接 `call(op=info) 失败：Cannot read properties of undefined (reading '0')`，另有一部分源直接 `超时（30009ms）`。前三版（#43 / #44）都只治了症状。
  - 根因一（转圈 30s）：`runtime.js` 的 `looksLikePromiseMisuse` 正则宽到 `/cannot read propert|of undefined|of null|is not a function|is not valid json|unexpected token/i` —— 接口改版、字段缺失、站点返回网页这类**普通业务报错全都会命中**。命中后 `syncOnly[key] = true` 并且 `B.storageSet('venera:net_sync:' + key, '1')` **落盘持久化**：这台机器上该源从此永久走 `httpSyncRaw`（阻塞式同步桥），一次 HTTP 就把共享 JS 线程占满 6~12 秒，后面的详情请求只能排队到 30 秒上界。**重启也不会恢复**。
    - 修法：拆成两级判据。宽判据 `mayNeedSyncBridge` 只决定「这次要不要用同步桥再试一遍」（代价一次重复调用）；是否把源钉成「只能用同步」改成**同一条报错连续出现两次**（`syncSuspect` 记 `{hits, message}`，任何一次异步成功即清零），且结论**只存内存**、钉住后再失败立刻解钉。旧标记 `venera:net_sync:*` 在 `__veneraRegister` 里顺手 `storageDelete`，不再回灌。
  - 根因二（`reading '0'`）：`init()` 之前只在第一次调用时现场跑，且 #44 引入的 `INIT_TIMEOUT_MS` 把「等超时」当成「已完成」。上游（`venera/lib/foundation/comic_source/parser.dart`）的做法是**解析完成即触发 init、且完全不 await**；`init` 填的正是 `apiDomains` 这类被 `loadInfo` 直接下标访问的状态。
    - 修法：`registerSource` 内部调 `fireInit`（注册即触发，对齐上游）；`INIT_STATE` 记 `pending / done / failed`；**调用不再等 init**，`ensureSource` 只负责把它跑起来，失败之后由 `retryAfterInit` 按操作类型补等一次再重试（详情 / 目录 / 正文 15s、搜索 / 分类 5s、其余 0）。这样「不需要 init 的源」零额外开销、「需要的源」毫秒级失败后补等即成功、「init 卡死」也只有一个补等上界。`failed` 后 30s 冷却（`INIT_RETRY_COOLDOWN_MS`）自动重试一次，避免源站一时不通就让该源本次进程内永久不可用。
  - 顺带修（失败要等两遍）：详情页串行问 `info` 再问 `chapters`，详情卡到 30s 失败后目录会把同一份 `loadInfo` 完整重跑一遍 —— 用户侧转圈一分钟。新增 `INFO_FAIL` 短时负缓存（5s）：紧随其后的 `chapters` 直接拿到同一个错误。同步重试前必须 `clearInfoFail(key)`，否则重试命中负缓存等于没试（这个坑在冒烟测试里被抓到过）。
  - 诊断转永久：`PROBE` 探针改为**只在 `info` / `chapters` / `content` 失败时**输出（操作名 + 耗时 + `init` 状态 + 抹掉 URL 的栈首帧），召回那种成百上千次失败不刷屏。定位结论已拿到，但保留它能省掉下一次「靠猜」。
  - 根因三（**加载不出内容 / 引擎被占死**）：`httpAsync` 完成后走 `wv.post { evaluateJavascript("__veneraHttpDone(...)") }` 通知 JS —— 那是**应用主线程**。首页聚合几十个源时主线程被占住，通知全排在队列里，JS 侧那些 Promise 一个都结不了（真机看门狗实测 `pending=14`，一个都没回话）。
    - 修法：`runtime.js` 增加轮询取件兜底（`HTTP_POLL_TICK_MS`=250ms，只处理超过 `HTTP_POLL_MIN_AGE_MS`=1s 还没收到通知的请求），走 JS 定时器 + 同步桥 `httpTake`，完全不经过应用主线程；推送仍是快路径。另加 `投递延迟`/`HTTP 闸门等了`/`dispatch 偏慢` 三条埋点，确认是否真的被卡。
  - 根因四（**放弃的调用停不下来**）：Kotlin 侧 30 秒超时放弃后，JS 里源的 `loadEp`（「一页一次请求」的循环）仍在继续。实测退出阅读器后 10 秒还发了 35 个请求，把共享 JS 线程与 HTTP 闸门长期占满 —— 于是**别的什么都加载不出来**。
    - 修法：`awaitCall` 的 finally 里若 `deferred` 未完成就调 `abortJsCall(callId)` → JS `__veneraAbort` 打标记；`Network.*` 在下一次调用时若「一个正常调用都没有、但有被放弃的调用」就直接抛 `调用已取消`，把循环打断（`orphanedNetwork()`）。JS 侧另有硬上界兜底（`CALL_HARD_CAP_MS`=45s、`content` 90s）。
  - 根因五（**章节加载不出内容**）：`serializeImages` 里 `onImageLoad` 是**串行** `for` + `await`。图库类源（`loadEp` 只返回页码，真实地址在 `onImageLoad` 里逐张解析，如 ehentai）一章几十页就是上百次往返，几分钟才返回 —— 上层早就超时了。
    - 修法：新增 `mapLimit`，`onImageLoad` 按 `IMAGE_RESOLVE_CONCURRENCY`=8 并发解析，结果按下标回填保证顺序；`content` 的 Kotlin 上界单独提到 `CONTENT_TIMEOUT_MS`=60s。
  - 顺带放宽：`content` 的 Kotlin 上界单独提到 `CONTENT_TIMEOUT_MS`=60s —— 逐页取图的源一章几十页就是几十次往返，30 秒必然取不完，那正是「章节加载不出内容」。有取消机制兜底，放宽不会回到「一个卡死的源堵住引擎」。
  - 回归：新增 `tools/venera-runtime-smoke.js`（Node + `vm` 假宿主，不需要 WebView），24 例覆盖 —— 注册即触发 init、慢 init 源能出详情、目录与详情共享一次加载、负缓存生效且不耗时、同步写法源两级判据（第 1 次救回不钉死 / 第 2 次钉住 / 第 3 次直接同步）、结论不落盘、普通业务报错不钉死、init 卡死时最坏耗时 ≤17s 且错误可读、推送被卡住时轮询能取到结果、放弃后死循环被立刻打断、**逐张解析图片是并发的且顺序不乱**。`node tools/venera-runtime-smoke.js` → 24/24。
  - 涉及：`assets/venera/runtime.js`、`source/venera/VeneraEngine.kt`、`tools/venera-runtime-smoke.js`。

- [x] **46. 标签搜索：去掉「继续往下翻」按钮改上滑翻页 + 修「进作品返回后不再加载」** ✅ v1.8.9.6
  - 需求一（按钮改手势）：列表到底后页脚挂着一个「继续往下翻」的 `TextButton`，用户要求去掉、改成上滑就翻。那个按钮除了多点一步，还常被当成一句说明文字（看着像「内容就到这里」），实际上路是通的。
    - 修法：`LoadMoreFooter` 的到底分支只留两行文字（到底原因 + 「继续上滑可再试一次」），按钮删除。新增 `SwipeContinueConnection`（`NestedScrollConnection`）挂在 `LazyVerticalGrid` / `LazyColumn` 上，在 `onPostScroll` 里判 `available.y < 0`（列表已经推不动、用户还在往上推）并累积位移，超过 `SWIPE_CONTINUE_THRESHOLD_DP`=72dp 才触发 `loadMore(force = true)`，两次之间 `SWIPE_CONTINUE_COOLDOWN_MS`=900ms 冷却；往回拉（`available.y > 0`）立刻清零，避免来回蹭凑满阈值。没到底时列表会把滚动全部消费掉、`available.y` 恒为 0，所以不需要额外判「是否到底」。
    - 坑：`enabled` 里不能读 `displayResults` —— 它是 `remember(results)` 算出来的普通值，被 `derivedStateOf` 的 lambda 捕获后永远是创建那一刻的旧值（结果从空变有之后仍判 false，手势永远不触发）。必须读 `results`（`collectAsState` 的 State 委托），每次求值都会读 `State.value`，变化能被追踪。
  - 需求二（返回后不再加载）：`paging`（翻页上下文：标签、入口、源列表、是否单集、交集缓存）以前只在整轮召回**全部结束之后**才赋值；而点开某条结果时会调 `abandonBackgroundWork()` 主动取消 `searchJob` 以腾出全应用共用的 JS 线程（v1.8.9.2）。**点得快就永远走不到赋值那一步**，`paging` 恒为 null，返回搜索页后 `loadMore()` 第一行 `paging ?: return` 直接退出 —— 用户侧就是「进去看了一部，回来怎么滑都不再加载」。
    - 修法：把 `PagingContext` 的建立**提前到召回之前**（此时 `knownEntries` / `usedSources` 已经确定，不需要召回结果），`nextPage` / `_hasMore` / `_sourceCount` 一并前置；召回结束后只补 `union`（`paging = paging?.copy(union = outcome.union.orEmpty())`），只有 `final.isEmpty()`（一条结果都没有）时才 `paging = null` 收回翻页能力。中途取消只会让这一页结果不完整，不会再砍掉「继续往下翻」的能力。
    - 涉及：`ui/screens/tag/TagSearchViewModel.kt`（`search()` 的召回前置、召回尾部的 `paging` 收尾）、`ui/screens/tag/TagSearchScreen.kt`（`LoadMoreFooter`、`SwipeContinueConnection`、两处列表的 `nestedScroll`）。

---

- [x] **47. 标签页显示每个标签的已收录数 + 标签搜索先出「已收录」再补「未收录」** ✅ v1.8.9.7（本地优先 v1.8.1.2 已有，本次补计数与角标）
  - 需求（用户提出）：① 标签页每个标签上显示「已收录 N 部」；② 标签搜索时先把本地已收录的结果秒出来，再开始对未收录的源做网络召回。
  - 现状：`TagInstanceDao.itemCount(type)` 只有「按类型」的去重总数，没有按标签的计数；标签页的标签来自标签池，chip 上不带任何数量信息。标签搜索目前是「召回 → 判定 → 展示」一条线，本地索引只服务打标 / 重建，不参与首屏。
  - 实现方向：
    - **计数**：`TagInstanceDao` 新增 `@Query("SELECT tag, COUNT(DISTINCT sourceId || '|' || itemId) AS n FROM tag_instances WHERE itemType = :type GROUP BY tag")`，返回 `List<TagCount>`（tag + n）。`TagIndexRepository` 包一层并加内存缓存 —— 标签页会一次性铺几十上百个 chip，不能每个都查一次库。chip 上显示 `N`（为 0 不显示，避免视觉噪音）。
    - **搜索首屏**：`TagSearchViewModel.search()` 开头先按选中标签组内 OR 查本地，**立即 emit 一版结果**，状态文案标成「已收录 N 部 · 正在补充新内容」；随后再发起原有网络召回，回来的条目增量追加、去重、不打乱已看到顺序。
    - **判定复用**：本地条目本来就是按标签收录的，可以跳过标题过滤直接进结果；只有网络新回来的条目才走 v1.8.9.1 的判定链。
    - **别踩 #46 的坑**：首屏本地结果不能打断 `PagingContext` 的前置建立，否则「继续上滑翻页」会失效；`paging` 必须在召回前就位。
  - 涉及：`data/database/TagInstanceDao.kt`（新查询）、`data/repository/TagIndexRepository.kt`（计数 + 缓存）、`ui/screens/tag/TagSearchViewModel.kt`（search 首屏）、`ui/screens/tag/TagSearchScreen.kt`（chip 角标 + 首屏状态文案）。

- [x] **49. 单标签搜索只搜 8 个源（应覆盖全部，且可调）** ✅ v1.9.2.1
  - 需求（用户提出）：v1.9.2.0 上线双层搜索后，搜组内单个写法只问 8 个源，而整组搜索覆盖全部源 —— 同一组词两种口径，看着像单标签丢结果。
  - 根因：`TagRepository.AUTO_CREATE_SOURCES = 8`（自动新建标签）与 `ComicGenres.MAX_SOURCES_PER_GENRE = 8`（题材词轮转绑定）两处写死。宽标签（漫画无码 / 全彩、视频属性词）走的是 `pool.size` 分支，所以只有普通单标签被截到 8。
  - 实现：两处上限合并成一个设置项 `tag_single_search_sources`（0 = 全部可搜索源，默认），`TagRepository` 通过 `singleSourceLimit: suspend () -> Int` 注入读取（数据层不依赖 DataStore，单测给常量即可）；`TagPlan.keywordSourceLimit` 记录收集时用的值，`tags()` 比对不一致就自动重建标签池；`TagStore.LOGIC_VERSION` 10 → 11 让旧缓存一次性失效。设置页「标签搜索并发」下面加「单标签搜索源数：全部 / 32 / 24 / 16 / 8」。
  - 代价：漫画可搜索源约 36 个，默认并发 24 下约 2 轮；怕慢的用户可调小。
  - 涉及：`core/preferences/PreferencesManager.kt`、`data/repository/TagRepository.kt`、`data/cache/TagStore.kt`、`di/AppContainer.kt`、`ui/screens/settings/SettingsViewModel.kt`、`SettingsScreen.kt`、`core/util/ComicGenres.kt`（常量降级为历史档位）、`TagRepositoryComicGenresTest.kt`。

- [x] **50. 「全部标签」面板把组别系列提到普通标签上面** ✅ v1.9.2.1
  - 需求（用户提出）：组别排在几百个普通标签后面，翻起来太费劲。
  - 实现：`AllHotTagsSheet` 里把「组别系列」整段挪到「普通标签」之前，并给普通标签补一个小标题；两段仍各自分批展开（`TAG_GROUP_PAGE` / `TAG_SHEET_PAGE`），不做全量渲染。
  - 涉及：`ui/screens/tag/TagSearchScreen.kt`（`AllHotTagsSheet`）。

- [x] **51. 修：搜组内单个写法时，已选标签上的「（组 N）」数字不涨** ✅ v1.9.2.2
  - 现象（用户提出）：搜组下的成员词（如「彩绘」）时，它所在组那一行的组收录数一动不动。
  - 根因：v1.9.2.0 起索引按 `TagAlias.indexNameOf` 入库 —— **组内成员保留原词**，只有「整组写法」才归到组首词。而 chip 上的整组数直接取 `tagCounts[groupHeadOf(tag)]`，组首词那一行只统计了「用组首词打标」的那部分，成员搜出来的结果落在成员自己名下，组首词的计数自然不动。
  - 实现：新增「按组并集去重」口径，不再读组首词单行。
    - `TagInstanceDao.distinctItemCount(type, names)`：`COUNT(DISTINCT sourceId || '|' || itemId) ... tagName IN (:names)`，同一部作品被组内多个写法命中只算一次。
    - `TagIndexRepository.groupCounts(type, heads)`：按 `TagAlias.membersOfGroup(head)` 展开组内全部写法再查并集，key 仍是组首词；只算传进来的几个组（组总数上百，每次全量算纯属浪费）。
    - `TagSearchViewModel` 新增 `groupCounts` StateFlow + `observeGroupCounts()`：`combine(_activeTags, countsTick)` 收集，`collectLatest` 收敛连续触发；`refreshIndexStats` 末尾 `countsTick++`，让「索引写入新行但已选标签没变」也能重算。
    - `TagSearchScreen.selectedChipLabel(tag, counts, groupCounts)`：整组数改从 `groupCounts` 取，与自身数不同才显示「（组 N）」。
  - 涉及：`data/database/TagInstanceDao.kt`、`data/repository/TagIndexRepository.kt`、`ui/screens/tag/TagSearchViewModel.kt`、`ui/screens/tag/TagSearchScreen.kt`。

- [x] **52. 热门推荐行按组出条目（排序算上组别，名字带「组」）** ✅ v1.9.2.2
  - 需求（用户提出）：「推荐的标签排序算上组别，名字得带组」。
  - 现状：推荐行（`_hotTags`）取的是扁平标签列表的前 12 个 —— 同一个同义组的几个写法各占一个坑，看着像几个不相干的词（其实点哪个都在搜同一批），而真正好用的「整组」入口（`组首词 + 组`）根本不在推荐里。
  - 实现：
    - 新增 `HotTagEntry(tag, count, isGroup)` + `hotEntries` StateFlow；一个多写法组只出一条「组首词 + `TagAlias.GROUP_SUFFIX`」，收录数取**整组并集去重**（复用 v1.9.2.2 的 `groupCounts`），与普通标签同榜按数排。
    - **别对全部组各打一次 COUNT**（组总数上百、而只要 top 12）：先用「组内各写法计数之和」当上界降序排（并集 ≤ 和），边解析边比，凑满名额且后面候选的上界追不上第 N 名就 `break`；再叠加 `groupUnionCache`（键 = 成员计数之和），索引每写一批新行时只有真正涨了的组会重算。
    - 触发：新增 `planTick`（`applyTagPlan` 里 +1）+ 复用 `countsTick`，`observeHotTags()` 用 `combine(...).collectLatest` 收敛；**必须放在 `_activeTags` 之后那个 init 里**（同 #51 的坑）。
    - 顺带修一处闪退：`observeGroupCounts()` 最初写在类顶部 init，`_activeTags` 尚未初始化 → `combine` 里 NPE 直接闪退（装机实测），已挪到 `_activeTags` 之后的 init。
  - 涉及：`ui/screens/tag/TagSearchViewModel.kt`、`ui/screens/tag/TagSearchScreen.kt`（推荐行改读 `hotEntries`，chip 直接用条目自带的 count）。

## 五、RSS

- [x] **16. RSS 源批量管理** ✅ v1.8.3.0
  - **分组**：`RssFeedEntity.groupName` 字段历史上已有（v1.3.1.0 建表时预留），本轮补齐「能用的 UI + 批量改分组」：
    顶部新增分组筛选行（全部分组 / 未分组 / 各分组名），长按分组 chip 可重命名（整组改名）；
    单源长按管理弹窗补「分组」输入框，并给出已有分组的一键 chip，省得手打变成新分组。
  - **批量删除**：顶栏「管理订阅」进入管理态 —— 源列表按分组分节、分节标题可折叠，
    每行复选框，顶栏全选 / 反选，底部浮条「分组 + 删除」。
    删除前查一次文章数，弹「删除 N 个订阅？会同时删除 M 篇文章」二次确认。
  - 新增 DAO：`updateGroupBatch` / `getGroupNames` / `deleteFeeds` / `deleteArticlesOfFeeds` / `countArticlesOfFeeds`；
    仓库层 `deleteFeeds` 先删文章再删源（`rss_articles` 无外键，顺序反了就留孤儿），500 条分块。
  - 单源删除也统一走二次确认（原来直接删，误触就丢整源文章）。
  - 涉及：`RssDao.kt`、`RssRepository.kt`、`RssRepositoryImpl.kt`、`RssScreen.kt`。

- [x] **22. RSS 期刊改造：顶刊题录 / 引用导出 / PDF / 全文** ✅ v1.8.5.0
  - **期刊订阅**：`JournalCatalog` 内置 Science / Nature / Cell / Chemical Science / PNAS / JACS
    六本预设（ISSN 全部经 Crossref 验证），订阅页顶栏「书」图标打开期刊面板；
    搜索框走 `CrossrefClient.searchJournals`，可按刊名 / ISSN / 出版社订阅 Crossref 收录的任意期刊。
    主路径选 Crossref 而非官方 RSS：ACS 与 RSC 的 RSS 实测 403（Cloudflare），
    且 Crossref 的 `/journals/{issn}/works` 免 key、返回的结构化题录比各家 RSS 字段还齐。
  - **虚拟订阅源**：`JournalFeed` 把 `crossref:issn:xxxx-xxxx` 伪装成标准 `ParsedFeed`
    （guid 用 DOI、link 用 doi.org、contentHtml 用摘要、paperMeta 全量），
    `RssRepositoryImpl.fetch()` 开头按 ISSN 分流 —— 订阅 / 增量 / 未读 / 分组 / 收藏 / 阅读页零新增链路。
  - **题录解析**：`PaperMetaParser` 吃下 Prism（`prism:doi` / `prism:volume` / `prism:number` /
    `prism:startingPage` / `dc:creator` / `dc:date`）与「正文里的一句期刊引用」两条路径；
    普通博客不会误判成论文（`looksLikeCitation` 守卫 + `hasContent` 只认书目字段）。
  - **引用导出**：`PaperCitation` 生成 BibTeX / RIS；`PaperPdf` 按 DOI 前缀拼 PDF 直链
    （Cell / RSC 需从原文链接抠 PII / 期刊代码），拼不出就不显示按钮。
  - **阅读页增强**：`ArticleBodyExtractor` 抓原文页抽正文（Highwire `citation_*` meta →
    摘要容器 → 文本量最大容器），付费墙下也能读到摘要；可再按 DOI 向 Crossref 补题录。
    补全逐字段「补空」（`PaperMeta.mergeWith`），不整体替换 —— Crossref 与页面 meta 各有所长。
  - **先问 Crossref 再抓原文页**：实测 Science / PNAS / Cell / ACS 原文页全是 Cloudflare
    挑战页（403），Nature 对无 cookie 客户端返回 404 —— 直接抓原文页基本白跑。
    Crossref 免 key 无反爬，且 RSC（Chemical Science）有 abstract，够长时不再抓原文页。
  - `ArticleBodyExtractor.blockedReason` 认 Cloudflare 挑战 / 404 / 登录墙并给出人话原因；
    动作结果在题录卡里**常驻**（不用 Toast 一闪而过）。
  - 期刊源自动归入「期刊」分组，分组筛选下期刊与博客 / 资讯站可分开看。
  - `rss_articles` 新增 `doi` / `paperMetaJson` 两列（DB version 16，`MIGRATION_15_16`）。
  - 涉及：`core/rss/{PaperMeta,PaperCitation,PaperMetaJson,PaperPdf,CrossrefJson,CrossrefClient,
    JournalCatalog,JournalFeed,ArticleBodyExtractor}.kt`、`RssParser.kt`、`RssRepositoryImpl.kt`、
    `JournalDialogs.kt`、`RssReaderScreen.kt`。

- [x] **29. PDF 导入功能：本地 PDF 直接添加到订阅的书架** ✅ v1.8.6.0
  - 现状：应用内 PDF 阅读（`ui/screens/pdf/`，v1.8.5.1）只吃 PDF 直链 ——
    `PdfViewerViewModel` 收 `url`，经 `PdfFileCache` 下载后 `PdfRenderer` 打开，没有本地文件入口；
    本地导入（书架 / 首页「加载本地资源」）只支持 TXT（picker 限 `text/plain`），
    落到 `LocalBookStore` 由小说 / 漫画书架消费，订阅侧没有本地文档位。
  - 需求：订阅模块提供「导入 PDF」入口 —— 系统文件选择器选本地 PDF → 复制进应用私有目录 →
    **直接出现在订阅的书架 / 列表**，点击即读（复用 `Routes.PDF_VIEWER`）。
  - 实现要点：
    - 入口放 `RssScreen.kt` 顶栏（与期刊面板「书」图标同段），单选 / 多选按需定。
    - 存储：PDF 不进 `books` 表（那是小说 / 漫画书架）；用订阅侧独立存储，
      若需新实体 / 新表，按备注规矩写 Room 迁移并自增 DB 版本。
    - 阅读：`PdfViewerViewModel` 目前只认 http url，需支持本地路径
      （如把导入文件纳入 `PdfFileCache` 键空间，或给 VM 加 local 分支 ——
      注意分享用的 FileProvider 分支别受影响）。
    - 管理：订阅列表内长按可删除（同步清理文件）；阅读进度可参考 `WatchProgress` 的思路。
  - 涉及：`RssScreen.kt`、`Routes.kt`、`ui/screens/pdf/PdfViewerViewModel.kt`、`PdfFileCache.kt`、
    `AppDatabase.kt`（若新表）。
  - 实现（v1.8.6.0）：新建 `rss_pdfs` 表（`RssPdfEntity` + `RssPdfDao`，DB version 17 / `MIGRATION_16_17`），
    `core/rss/RssPdfStore.kt` 负责导入（`contentResolver.openInputStream` → `filesDir/rss_pdf/<uuid>.pdf`，
    先验 `%PDF` 魔数、128MB 上限）与删除（库记录 + 文件同清）。
    订阅页顶栏加 `PictureAsPdf` 图标（picker 限 `application/pdf`），主列表顶部「本地 PDF」分区与文章混排，
    点击走 `Routes.PDF_VIEWER` 的 `file://` 地址；`PdfViewerViewModel.load()` 加本地分支（同样验魔数后直接 open），
    `res/xml/file_paths.xml` 补 `files-path rss_pdf`（分享用）。长按删除带二次确认。

- [x] **23. PDF 阅读增强：夜间反色 / 跳页 / 文字层** ✅ v1.8.7.2
  - 现状（v1.8.5.1）：应用内只做「整页适配 + 缩放 + 翻页」，够读完一篇，但有三处明显的欠账。
  - **夜间反色**：页面是白底位图，深色主题下全屏白得刺眼。可加一个渲染开关，
    用 `ColorMatrix` 反色后再把亮度压回去（别直接 invert —— 图表和照片会变成负片），
    偏好存 `PreferencesManager`，默认关。
  - **跳页**：底部页码目前只显示不可点。论文按页引用（"见第 7 页"）时得划七下，
    改成点页码弹输入框 + `scrollToPage`。
  - **文字选择 / 全文搜索**：`PdfRenderer` 只出位图，拿不到文字层，这两件事做不到。
    要做得换 PDFium 类库（每个 ABI +8~15MB，项目已经有 ONNX 的 18MB/ABI），
    先看有没有真实需求再决定。
  - 实现（v1.8.7.2）：
    - **夜间反色**：新增 `core/pdf/PdfNightFilter.kt` —— 合成矩阵 `dim ∘ invert`（`DIM = 0.82f`，
      白纸 255→0、黑字 0→209），走 `ColorMatrixColorFilter` + `Canvas` 重绘。滤镜放在**渲染管线最后一环**
      （缓存里存的就是套完滤镜的位图），翻转开关时 `pageCache.evictAll()` 强制重渲；
      阅读页顶栏 `InvertColors` 图标与设置页同一个偏好 `KEY_PDF_NIGHT_INVERT`（默认关），
      页面底色在夜间模式下由白改黑（否则 `ContentScale.Fit` 的留白仍是一片亮）。
    - **跳页**：新增 `core/pdf/PdfPageJump.kt`（纯函数解析 1~pageCount，非法返回 null），
      底部页码改 `TextButton` → `AlertDialog` + `OutlinedTextField`（只收数字、边输边校验、
      自动聚焦弹数字键盘、回车即跳）。
    - **文字层**：确认不做。`PdfRenderer` 只输出位图，取文字层必须换 PDFium / MuPDF 类库
      （每 ABI +8~15MB）；当前「复制一段正文」的真实需求接近零，先记账不动。
    - 单测：`PdfNightFilterTest`（白底变黑 / 黑字压暗不到纯白 / 灰度单调 / alpha 透传 / 逐通道反色）、
      `PdfPageJumpTest`（越界、单位后缀、小数、未打开文档等 7 组）。

- [x] **30. PDF 接管外部「用其他软件打开」** ✅ v1.8.7.2
  - 现状：应用只是 PDF 消费者（订阅里拿链接自己下），系统选择器里看不到本应用 ——
    微信/QQ 收到、文件管理器点开、浏览器下完点通知，都得先另存再进来找。
  - 实现：`MainActivity` 加两条 `intent-filter`（`VIEW` + `SEND`，`mimeType=application/pdf`，
    带 `android:label` 让选择器显示应用名）；新增 `core/pdf/PdfIntentImport.kt` 负责
    「临时授权的 `content://` → `filesDir/pdf_inbox/<清洗后的文件名>.pdf`」的复制（同名同大小复用、
    先验 `%PDF` 魔数），复制完推给 `AppNavHost` 直接跳 `Routes.pdfViewer(file://…)`。
  - 未改 `launchMode="singleTop"`：改了会让 `novelreader://search` 深链在应用已前台时走进 `onNewIntent`
    而 `setContent` 里那段深链解析不会重跑，等于把深链弄坏；多开一个实例的代价只是返回键多退一层。
  - 只声明 `content://`：Android 7.0 起 `file://` 共享会被 `FileUriExposedException` 拦掉，
    声明了也匹配不到。

- [x] **24. RSS 订阅入口增加设置开关（默认关）+ 入口下移 + 阅读体验完善** ✅ v1.8.6.0
  - 设置项「RSS 订阅入口」：`SettingsScreen.kt` 加开关，`PreferencesManager.kt` 新增 key，**默认关闭**。
  - 现状：RSS 入口是首页顶栏的 RssFeed 图标按钮（`ui/screens/common/HomeScreen.kt` 的 `onOpenRss`）。
  - 开关开启后，把 RSS 订阅入口从顶栏搬到「订阅，小说，漫画，视频」分类栏下方；关闭时保持原样。
  - 阅读体验完善：`ui/screens/rss/RssReaderScreen.kt` / `RssScreen.kt` 的阅读排版、下拉刷新、已读状态、
    正文抽取（`core/rss/ArticleBodyExtractor.kt`）等细节。
  - 涉及：`SettingsScreen.kt`、`SettingsViewModel.kt`、`PreferencesManager.kt`、`HomeScreen.kt`、`ui/screens/rss/`。
  - 实现（v1.8.6.0）：`KEY_RSS_ENTRY_BELOW`（`rss_entry_below`，默认 false）→ 设置页「订阅（RSS）」区块开关；
    开启后首页顶栏 RssFeed 图标条件隐藏（`if (!rssEntryBelow)`），分类导航下方首行渲染 `RssEntryRow` 常驻入口。
    阅读体验：`RssReaderScreen` 顶栏加 A-/A+ 调正文字号（`KEY_RSS_FONT_SIZE`，12~24 默认 16，行高按 1.6 倍联动）。

---

## 六、云端标签导入

- [x] **17. 云端导入增加进度条** ✅ v1.8.3.0
  - 三段加权进度：下载 55% → 解析 5% → 写库 40%，弹窗显示「阶段名 / 百分比 / 明细 / 不定态进度条」。
    明细文案：下载阶段 `3.2 MB / 12.4 MB`，写库阶段 `小说 16691 / 16691`。
  - **服务器不给 Content-Length 时**（jsDelivr 走分块传输，实测就是 -1）百分比无意义，
    改为显示 `--` + 无参 `LinearProgressIndicator`（流动条纹）+「已下载 X MB」，否则会出现
    「下载了 7.4 MB 却显示 0%」的假进度。
  - **取消**：下载/解析阶段可取消，写库阶段按钮禁用并提示「正在写入本地标签库，请勿退出应用」。
    下载是阻塞流式读，协程 `cancel()` 打不断 `read()`，所以在进度回调里查 `@Volatile` 取消标志抛 `CancellationException`；
    写库只在「类型边界」检查取消，保证每个类型要么整批写完、要么完全没写（不会出现 local_tags 写了、tag_instances 没写）。
  - 新增 `HttpClient.getTextWithProgress`（临时文件 + `downloadFile` 流式读取 → UTF-8 解码 → 删临时文件），
    `downloadFile` 补 `timeoutMs`（大文件 20s 读超时不够用；注意该参数必须放在最后一个 lambda 参数之前，否则尾随 lambda 会绑到它）。
  - 统一入口 `startTagImport(TagImportSource.Cloud/Url/Local)`，云端 / URL / 本地三个导入共用同一套进度与取消。
  - 涉及：`SettingsViewModel.kt`、`SettingsScreen.kt`、`TagIndexRepository.kt`、`HttpClient.kt`。

- [x] **38. 修：标签导入大型文件直接报错（导入不了）** ✅ v1.8.8.3（边读边解析 + 分块落库，内存与文件大小解耦）
  - 现象：设置页「标签导入」选本地大型 tag_table.json（十几 MB 起）后立即失败，只弹「标签导入失败：…」；云端 / URL 导入是同一条链路，小表能过、大表必挂。
  - 根因方向（待复现实锤）：整条链路把全表在内存里复制了 3~4 份 ——
    ① `SettingsViewModel.loadTableText` 本地分支 `stream.readBytes().toString(UTF_8)`（`SettingsViewModel.kt:332-337`），byte[] 与 String 各一份；
    ② `TagTable.parse` 先 `JsonParser.parseString(text)` 建完整 JsonObject 树（`core/util/TagTable.kt:86`），再 `gson.fromJson` 建模型（`Payload.items`），峰值 ≈ 3 倍文件体积以上，低内存机型直接 OOM。
  - 报错误导性：`TagTable.parse` 用 `runCatching { … }.getOrNull()` 把 OOM / JsonParseException 一并吞掉返回 null，用户看到的是「打标表解析失败（不是有效的 tag_table.json）」—— 文件明明是好的，只是太大。
  - 可照搬前案：#21「源导入文件太大」的三处修法（IO 线程分块读、不进输入框、流式解析带进度）；导出侧 #20 已用 `JsonWriter` 流式写，导入侧应对称地流式读。
  - 可选方向（按性价比）：① 本地分支改流式读 + `JsonReader` 逐条解析 `items`，边解析边按类型合并写库，别等全表 parse 完；② parse 失败时带出真实异常（至少打日志 + 文案区分「格式不对」与「文件过大 / 内存不足」）；③ 导入前给体积提示 / 上限（参考 `RssPdfStore` 的 128MB 上限与魔数校验先例）。
  - 涉及：`ui/screens/settings/SettingsViewModel.kt`（`loadTableText` / `startTagImport`）、`core/util/TagTable.kt`（`parse`）、`data/repository/TagIndexRepository.kt`（`importTagTable` / `downloadCloudTable`）、`core/network/HttpClient.kt`（`getTextWithProgress`）、`ui/screens/tag/TagSearchViewModel.kt:237`（另一个导入入口，同样要扛大文件）。

---

## 七、更新 / 导入 / 导出性能

- [x] **18. 检查更新下载时不能被打断** ✅ v1.8.3.0
  - 根因：下载协程挂在 `SettingsViewModel.viewModelScope` 上，**退出设置页（ViewModel 被清）= 下载被 cancel**；
    弹框「取消」也直接丢掉进度，重新点又从头拉十几 MB。
  - 实现：下载搬进进程级单例 `UpdateDownloadManager`（`SupervisorJob + Dispatchers.IO` 的独立作用域），
    与页面 / ViewModel / Service 生命周期全部解耦；进度是一份 `StateFlow`，进出设置页都在。
  - 弹框改成随时可关：下载中按钮文案是「后台下载」，关掉只是收起弹框，下载继续；
    设置页「检查更新」下方常驻一行「正在后台下载 vX… 42%」+ 进度条（重进页面时可见）。
  - **断点续传**：`HttpClient.downloadFile` 新增 `resumeFrom`，按 `.part` 已有长度发 `Range: bytes=N-`；
    服务端返回 206 就追加写，返回 200（不认 Range）自动截断重写，不会拼出坏包。
    中途失败退避 2s / 5s / 10s 重试 3 次，每次都从已下字节接着来；最后再用清单里的 `apkSize` 校验长度。
  - 安装包位置从 `cacheDir/update` 挪到 `filesDir/update`（cache 在磁盘吃紧时会被系统清掉），
    `file_paths.xml` 补 `<files-path>` 供 FileProvider 授权。
  - 涉及：`core/update/UpdateDownloadManager.kt`（新建）、`HttpClient.kt`、`UpdateChecker.kt`、
    `SettingsViewModel.kt`、`SettingsScreen.kt`、`res/xml/file_paths.xml`。

- [x] **19. 检查更新下载不能退到后台（保持前台）** ✅ v1.8.3.0
  - 实现：新增 `UpdateDownloadService`（前台 Service，`foregroundServiceType="dataSync"`，
    `POST_NOTIFICATIONS` / `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` 三个权限），
    通知渠道 `update_download`（IMPORTANCE_LOW，不响铃不振动）。
  - 通知内容：下载中显示「正在下载 vX · 42%（3.2 / 7.8 MB）」，续传时补「第 N 次续传」；
    完成变成「更新包下载完成 · 点击安装」（点通知直接拉起系统安装器）；失败变「更新下载失败 · 原因」。
    百分比没变就不重发通知（`setOnlyAlertOnce` + 本地去重），滑动通知栏不掉帧。
  - 进程被杀也不会「下载假死」：Service 只负责保活与展示，被系统掐掉后重新 start 一下
    就会接着订阅 Manager 的进度（`.part` 还在，续传继续）。
  - 下载完成时：应用在前台 → 直接拉起安装器并清掉通知；在后台 → 只留通知（后台起 Activity 会被系统拦）。
  - Android 13+ 在点「下载更新」前申请一次通知权限（不给也能下，只是看不到进度）。
  - 涉及：`core/update/UpdateDownloadService.kt`（新建）、`AndroidManifest.xml`、`SettingsScreen.kt`。

- [x] **20. 标签导出太慢** ✅ v1.8.3.0
  - 根因：老实现是「三类型 `buildTagTable` 全量读进内存 → 拼 Payload → Gson `setPrettyPrinting().toJson`
    成十几 MB 的 String → 再 `toByteArray()`」，同一份数据内存里存在 3~4 份；而且每条作品都要单独
    查一次 `tagsOf`（两万条 = 两万次查询），缩进格式还把文件撑大一倍。
  - 实现：新增 `TagIndexRepository.exportTagTable(types, out, onProgress)` ——
    直接用 `JsonWriter` 往调用方给的 `Writer` 里写；按 `EXPORT_PAGE = 500` 分页查 `local_tags`
    （新 DAO `pageOfType`，`ORDER BY sourceId, itemId` 保证分页不漏行），每个类型的 `tag_instances`
    只读一次建 `Map<作品, 标签>`，不再逐条查库；内存里最多只有一个分页。
    输出紧凑 JSON（消费方是程序，缩进只增加体积和 I/O）。
  - 设置页「标签导出」与标签搜索页「导出收录清单」都改走这条流式路径，进度条按已写条目数推进；
    写完用 `CountingOutputStream` 顺手统计字节数，提示「导出完成：XXXX KB」。
  - 涉及：`LocalTagDao.kt`、`TagIndexRepository.kt`、`SettingsViewModel.kt`、`TagSearchViewModel.kt`、
    `TagSearchScreen.kt`。

- [x] **21. 源导入时文件太大会卡死** ✅ v1.8.3.0
  - 三处卡点全修：
    1. **文件在主线程读**：源导入页原来在文件选择回调里直接 `readText()`，几十 MB 必 ANR。
       改为 `SourceManageViewModel.loadSourceFile()`：IO 线程按 64KB 分块读、回报「已读取 X MB」。
    2. **巨型文本塞进输入框**：几 MB 内容进 `OutlinedTextField` 会让每次重组都去测量整段文字。
       现在超过 20 万字符就**不回填输入框**，页面只显示文件卡片（名字 / 体积 / 字符数 /「过大，未预览」），
       点「导入」直接用 ViewModel 里的正文；粘贴判断也从 `lines()` 全量切分改成 `lineSequence()` 懒取首行。
    3. **解析没有进度**：`legado` 列表解析新增逐条回调（`parseListWithRawDetailed(raw, onProgress)`），
       沿 `SourceRepository.previewImport` → `SourceManager.previewImport` → `importLegado` 一路传下来，
       弹窗显示「解析源 · 1200 / 3000 个条目」；解析在 IO 线程，进度用百分比进度条。
  - 可取消：读取与解析阶段弹窗有「取消」，通过 `@Volatile importCancelled` 在回调里抛
    `CancellationException` 打断（协程 cancel 打不断 CPU 密集的解析循环）。
  - 新增单测 `SourceParseProgressTest`：逐条进度、单源报一次、回调抛异常可中断。
  - 涉及：`SourceManageViewModel.kt`、`SourceImportScreen.kt`、`SourceManager.kt`、`LegadoBookSource.kt`、
    `Repository.kt`、`SourceRepositoryImpl.kt`。

---

## 八、PC 打标工具（leimao-tagger）

- [x] **25. PC 自动打标增加「标签搜索遍历」管道**
  - 现状：`leimao-tagger/pc_tagger.py` / `pc_tagger_gui.py` 只走「收录清单 → 下封面 →
    WD14 ONNX 推理 → 词表映射」的视觉管道（v1.8.1.5）。
  - 需求：补上 App 已有的「用标签搜索遍历，将搜索结果自动打标」逻辑，参考：
    - `ui/screens/tag/TagSearchViewModel.kt` / `TagSearchScreen.kt`（标签搜索与结果遍历）
    - `data/repository/TagIndexRepository.kt` / `TagRepository.kt`（打标落库）
    - `core/util/TagTagger.kt` / `ComicTagLexicon.kt`（标签层与文本管道口径：
      `ORIGIN_STATION`=站方 100 分 / `ORIGIN_TEXT`=文本 60 分）
  - 实现要点：按标签逐个发起搜索 → 遍历搜索结果页 → 对搜索结果自动打标 →
    输出合并进 tag_table.json（与视觉管道结果合并时同名标签取更高置信度）。
  - GUI（`pc_tagger_gui.py`）暴露该模式的开关与进度展示；输出仍供 App 端「云端导入」消费
    （`publish_tags.py` 推送 GitHub 的链路不变）。
  - **已完成（2026-10-21，leimao-tagger v1.1.2）**：`source_engine` 各源补 `search()` / `can_search()`
    （legado `searchUrl`+`ruleSearch`、App JSON 源 `search.url` 含 `{{keyword}}`、MacCMS `ac=detail&wd=`）；
    新增 `tag_search.py`（词表 groups → 同义写法挑选与 App `searchTermsForQuery` 同口径 →
    全源轮转分配 → 逐标签搜索）；CLI 加 `--tag-search/--tags/--tag-limit/--tag-sources/--tag-terms/--tag-pages`；
    GUI 加「标签搜索遍历」开关与进度。搜索结果**只用于发现条目**，不把搜索词写成标签（打标证据化）。

---

## 九、主题与外观

- [ ] **48. 主题设置：软件字体 / 小说字体 / 小说背景 / 软件图标 / 软件背景**
  - 需求（用户提出）：设置里单独一个「主题」板块，能改五样 —— 软件字体（整个 App 的 UI 字体）、小说字体、小说背景、软件图标（桌面图标）、软件背景（App 背景图）。
  - 现状：只有 `darkThemeModeFlow`（深色模式三态）和 `novelFontFamilyFlow`（0/1/2 三档：系统 / 衬线 / 无衬线）。没有全局字体、没有背景图、没有图标切换。
  - 分阶段（按投入产出排序，建议按顺序做，每阶段可独立发版）：
    - **阶段 1 · 小说字体列表化 + 小说背景预设色**（小，风险低）
      - 字体：现有三档扩成「可选列表」——内置几款开源字体 + 支持导入本地 ttf/otf（复制到 `filesDir/fonts/`，用 `Font(File)` 加载）。阅读页 `fontFamily` 已经是参数传入，改动集中在设置与加载层。
      - 背景：除现有主题色外，加预设（纸黄 / 护眼绿 / 深灰 / 纯黑）与「跟随主题」；文字颜色按背景亮度自动切换，避免深底黑字。
    - **阶段 2 · 软件字体**（中）
      - 打包 2~3 款开源字体（子集化控制体积，单款尽量 < 2MB），在 `ui/theme` 里建 `AppTypography`，`MaterialTheme(typography = ...)` 在根节点切换；切换后需要整树重组（换 key 或重启 Activity 生效）。
      - 坑：Compose 的 `Font` 是按 `FontFamily` 缓存的，切换字体要换一个新的 `FontFamily` 实例，否则拿到的还是旧字形。
    - **阶段 3 · 软件背景**（中）
      - 选图（相册 `PickVisualMedia`）→ 复制到 `filesDir/background/` → 全局背景层（`Box` 底层 + `ContentScale.Crop`）。
      - 必须有**可读性兜底**：图片上叠一层按主题明暗的遮罩（浅色主题 40%~55% 白、深色主题 50%~65% 黑），否则列表文字看不清。阅读页有自己的背景，不叠全局背景。
    - **阶段 4 · 软件图标**（中，坑最多）
      - 做法：manifest 里为每套图标定义 `activity-alias`（指向 `MainActivity`，各带自己的 `android:icon`），切换时用 `PackageManager.setComponentEnabledSetting` 启用目标、禁用其它。**注意**：同一时刻只能有一个 alias 处于启用状态，`MainActivity` 本身不能带 LAUNCHER intent-filter。
      - 坑：部分桌面（尤其国产 ROM）不会立刻刷新图标，需要提示用户「若图标未变化，请重启桌面或重新添加」；卸载重装会回到默认图标；云备份/恢复不该带上这个状态。
      - 需要准备 3~4 套 mipmap（每套 5 个密度 + 自适应图标前景/背景）。
  - 涉及：`core/preferences/PreferencesManager.kt`（新 key：`app_font`、`novel_bg`、`app_bg`、`app_icon`）、`ui/screens/settings/SettingsScreen.kt` + `SettingsViewModel.kt`（主题分区）、`ui/theme/`（Typography、全局背景层）、`ui/screens/novel/NovelReaderScreen.kt`（字体与背景解析）、`AndroidManifest.xml` + `res/mipmap-*`（多套图标）、`MainActivity.kt`（根布局背景）。

## 十、Venera 源适配

- [x] **53. 参照 venera 官方对五个源做专项优化** ✅ v1.9.2.3
  - 需求（用户提出）：「参照 venera 官方仓库对 ehentai 源、绅士漫画源、jcomic.net 源、goda 漫画源、hitomi.la 源进行专项优化」。
  - 做法：源脚本本身是运行时从 venera-configs 拉的，所以**优化只能落在宿主侧**（`runtime.js` / `VeneraEngine` / `SourceRepairs`），逐条对齐官方 Dart 宿主的实现。
  - 逐项落地：
    1. **默认 UA 对齐官方**（修绅士漫画搜索 0 条）。官方 `lib/network/app_dio.dart` 用 `venera/v${version}`（**非移动端**），我们原来塞的是 Android 移动版 Chrome UA；源站按 `Mobile` 分词分流到移动版 DOM，而源里选择器全是照桌面版写的 —— 实测搜索页 `<p class="result">` / `gallary_wrap` / `<ul class="cc">` 命中数 0/0/0，换成官方串后 2/1/1。图片请求另有官方 `webUA`（桌面版 Chrome），一并对齐。新增 `core/network/UserAgents.kt` 统一两套口径，替换散在三处的硬编码。
    2. **对象 / 数组请求体自动 JSON 编码**（修 ehentai 整章图片全失败）。官方把 body 直接交给 Dio，Dio 遇到 Map 自动 JSON 编码；我们的桥只能传字符串，对象被 `String()` 成 `[object Object]` → 接口回错误 JSON → 源里 `reg[1]` 抛 `Cannot read properties of null`。现在 `normalizeBody()` 统一序列化并补 `content-type`。
    3. **`onImageLoad` 改为按需解析**（大章节打不开 / 被限流）。官方是在**图片真正加载时**才调（`lib/network/images.dart:143`），我们原来打开章节就把整章解析完 —— 实测某图站 1931 页的章节，全量预解析要 170+ 次请求、直接撞 90s 硬上限。现在只预解析前 `IMAGE_EAGER_RESOLVE_LIMIT`（24）张，其余下发 `venera-image:` 占位地址，进视口加载失败时经 `retryImage` 现场解析（复用「备用镜像」那条现成链路，`ImageFallback` 带 `script` 保证乱序还原不丢）。实测 1931 页：92s 超时 → **13.8s / 28 请求**。
    4. **瞬时网络故障重试**（goda）。`godamh.com` 偶发 TLS 握手失败 / 连接重置，一次失败就整页 0 条。`executeWithRetry()` 对 GET/HEAD 的 `SSLException` / `SocketException` / 超时类错误重试 3 次（退避 300/600ms），取消与 POST 不重试。
    5. **源码级补丁机制 + 修 jcomic 图片地址**。`SourceRepairs` 新增 `CODE_FIXES`（原文片段 → 替换），在 `putSource` 入库时应用，未命中只记日志、原样返回。jcomic 1.0.0 只读 `img.attributes["src"]`（空串），真实地址在 `data-locked="JCOMIC_TRAPS_…"`，按站点自己的算法 `strip 前缀 → 反转 → base64` 解出 —— 50 张图从全空变成全部拿到地址。
  - 工具侧同步升级 `tools/venera-source-probe.js`（不装机就能定位「哪个源哪一步坏了」）：
    - HTTP 从 curl 换成 Node 自带 fetch —— Windows 的 curl 是 **schannel** 后端，对 wnacg.com / godamh.com 会 `SEC_E_ILLEGAL_MESSAGE`，制造「探针报错、真机正常」的假故障；
    - 常驻工作池（NDJSON，默认 24 并发 = 真机 `MAX_CONCURRENT_HTTP`）—— Windows 上 Node 启动要 ~380ms，「一请求一进程」光启动就吃掉十几秒，hitomi 一次搜索 34 个请求实测 41.7s → 15.3s；
    - 源码补丁表直接从 `SourceRepairs.kt` 解析，保证「测的就是发出去的那份」；`images` 场景会统计惰性占位张数并实调一次 `retryImage` 验证。
  - 涉及：`core/network/UserAgents.kt`（新）、`source/venera/VeneraEngine.kt`、`source/venera/SourceRepairs.kt`、`source/venera/VeneraSourceAdapter.kt`、`assets/venera/runtime.js`、`core/image/LazyImage.kt`（新）、`core/image/CoverDefaultsInterceptor.kt`、`domain/model/ImageFallback.kt`（新）、`domain/repository/Repository.kt`、`data/repository/ContentRepositoryImpl.kt`、`ui/screens/comic/ComicReaderScreen.kt`、`ui/screens/comic/ComicReaderViewModel.kt`、`tools/venera-source-probe.js`、`tools/venera-http-helper.js`（新）。

- [x] **54. jcomic 图片地址只有 60 秒有效期，长章节读到后面会 403** ✅ v1.9.2.4
  - 现象：jcomic 的图片地址是 S3 预签名 URL（`X-Amz-Expires=60`），拿到地址 60 秒后失效，直链（去掉 query）也是 403。一章 50 页读超过一分钟，后面的图就全部加载失败；点「重试」也没用（地址已死，必须重新解析章节）。
  - 现状：`content` 的 GET 缓存默认只有 5s，所以地址本身是新的；问题是**地址的生命周期短于阅读时长**。
  - 落地（v1.9.2.4）：`ComicReaderViewModel` 新增 `maybeRefreshChapter()` —— 单张换址失败（`fallbackImage` 拿不到新地址）后累计计数，同章连续 3 张失败就重跑一次 `content`，按**下标**回填（`cur in fallbackTried` 的才替换，已显示的图不动）。每章上限 3 次、两次间隔 ≥5s，防「真没网」时打成死循环。日志 `ComicReader: 整章重解析图片地址：第 N 次，共 M 张`。
  - 附带修：`ComicReaderScreen` 的「回顶」`LaunchedEffect` 原本 key 里带了 `images`，任何一次图片列表变动（单张换址 / 整章重解析）都会把读者弹回第一页，现改为只按 `chapterIndex` 触发。
  - 参考位置：`ui/screens/comic/ComicReaderViewModel.kt` 的 `onImageFailed` / `maybeRefreshChapter` / `loadContent`。
  - 上游（venera 官方）同样没处理这个，属于源站设计导致，不是我们的 bug。
  - **2026-10-29 更正**：实测预签名地址在 `X-Amz-Expires=60` 之后 **75 秒仍然返回 200**（带会话 Cookie + Referer），所以「60 秒必失效」这一条不成立，真正的 403 来源是**图片请求没带站点会话 Cookie**（见 #58）。`maybeRefreshChapter()` 保留作为兜底，不必再把它当主要修复。

- [x] **55. 修：绅士漫画进得去但「无法获取章节」** ✅ v1.9.2.4
  - 现象：绅士漫画（wnacg）详情页打得开，目录一直空 / 提示无法获取章节。
  - 根因：单话作品的章节号是**空串**（`["", "全一话"]`，含义是「这本没有话号，`loadEp` 只传 comicId」）。`VeneraSourceAdapter.chapterList` 里有 `if (epId.isBlank()) return@mapIndexedNotNull null`，把这类章节整条丢弃 → 目录恒空。这个空 epId 正是上一版给 `chapters` 为 null 的源加的单话兜底产出的，等于自己造了兜底又自己丢掉。
  - 落地：`chapterList` 不再按空 epId 过滤；`VeneraChapterCodec.decode` 的 JSON 分支不再要求 `e` 非空（否则 comicId 含 `|` 的源会退回旧格式解析、还原出垃圾）。
  - 涉及：`source/venera/VeneraSourceAdapter.kt`、`source/venera/VeneraChapterCodec.kt`。

- [x] **56. 单源搜索只取第 1 页，需要「加载更多」/ 翻页** ✅ v1.9.2.6
  - 现象（用户提出）：「搜索都是一次性吗单源搜索，怎么漫画单源搜索出来的内容这么少？还是说我搞错了本来就只有这么点」。
  - 现状：**确实只有第 1 页**。`ComicSearchViewModel.search()` 调 `contentRepository.searchWithProgress(..., page = 1, ...)` 后就不再翻页，也没有「加载更多」入口；界面上的结果数 = 各源第 1 页的并集（多数源一页 20~40 条）。`searchWithProgress` 本身支持 `page` 参数，只是没人传。
  - 落地：照视频搜索（v1.8.8.0）的既有模式补上 —— `searchPage` + `_hasMore` + `_loadingMore` + `SearchResultMerge.Accumulator`（翻页只处理新到的一页）+ `loadMore()`；列表 `onNearEnd` 触底自动问下一页，`footer` 显示「共 N 部 · 继续下滑加载更多 / 已全部加载」。**判到底口径**：一页没新增不算到底（同作多源重复），连续 `REPEAT_PAGE_TOLERANCE = 5` 页都没新增才停。
  - 同步补齐**小说搜索**（同样的单页问题）；小说翻页**不重复跑 `verifyResults`**（「剔除 0 章死链」的校验只对第一页做一次，否则翻页请求量翻倍）。
  - 顺手把页脚组件从 `VideoSearchScreen` 的私有函数提到 `ui/components/SearchLoadMoreFooter.kt`，漫画 / 小说 / 视频三页共用。
  - 涉及：`ui/screens/comic/ComicSearchViewModel.kt`、`ui/screens/comic/ComicSearchScreen.kt`、`ui/screens/novel/NovelSearchViewModel.kt`、`ui/screens/novel/NovelSearchScreen.kt`、`ui/screens/video/VideoSearchScreen.kt`、`ui/components/SearchLoadMoreFooter.kt`（新）。

- [x] **57. 修：jcomic / 绅士漫画「章节后半部分一直转圈」** ✅ v1.9.2.5
  - 现象（用户反馈）：「jcomic.net 进去内容一直转圈不出来」「这两源还是一样的」。
  - 真机日志证据：`W ComicImage: 图片加载失败 err=IllegalStateException`，出现在 `content images=43` 之后 53ms —— 不是网络失败，是 Coil 遇到 `venera-image:` 这个未知 scheme 立刻失败。
  - 根因：v1.9.2.3 引入的「惰性占位」用**张数**判断要不要惰性（前 24 张预解析，其余下发占位）。但 `onImageLoad` 的成本因源而异：jcomic / wnacg 的 `onImageLoad` 只补一个 referer，**零网络开销**，43 张瞬间就能解析完，却被 24 张的闸门硬截断，后 19 张全落到按需解析那条路上 —— 那条路一旦不顺，用户看到的就是「后半章一直转圈」。
  - 落地：`serializeImages` 改成**按时间预算**推进（分批 8 张、每批前检查 `IMAGE_EAGER_BUDGET_MS = 1500`）。免费型 `onImageLoad` 整章一次解析完；真正逐张发请求的图库型源自然在 1.5s 处停下转惰性。`IMAGE_EAGER_RESOLVE_LIMIT` 从 24 放宽到 300（只作防呆硬上限）。
  - 实测：jcomic 14 张 / 绅士漫画 38 张均 `lazy = 0`（全部一次解析完）。
  - 附带：`onImageFailed` 对惰性占位补一条明确日志（「源未返回可用地址」），并**不再**对惰性占位触发整章重解析（重算出的 token 与原来逐字节相同，只会白打一次 `content`）。
  - 涉及：`assets/venera/runtime.js`、`ui/screens/comic/ComicReaderViewModel.kt`。

- [x] **58. 修：封面空白 / 正文图全不出来（图片请求缺站点会话 Cookie）** ✅ v1.9.2.8
  - 现象（用户反馈）：「封面没有，进入章节里面直接提示本章暂无可用图片」；v1.9.2.7 补了 Referer 之后正文图能拿到 27 条地址，但封面仍然空白。
  - 证据链（PC 侧用探针 + 直接打图床，2026-10-29）：
    - `images.<站点>` 一律返回 `403 text/html` + Cloudflare 封禁页（`server: cloudflare`，正文「Sorry, you have been blocked」），与请求头无关（裸请求 / 桌面 UA / 完整 `Sec-Fetch-*` 全是 403）；
    - **带站点会话 Cookie + Referer → `200 image/jpeg 117254B`**；不带 Cookie 只带 Referer → 403。**决定性差异就在 Cookie**；
    - 预签名 `X-Amz-Expires=60` 实测 **75 秒后仍 200**，过期不是问题（推翻 #54 里「60 秒后直链 403」的推断，重解析机制保留作兜底即可）。
  - 根因：封面与正文图由 `NovelReaderApp.newImageLoader()` 的 OkHttpClient 加载，它**没有 CookieJar**（`CookieJar.NO_COOKIES`）；源脚本的页面请求走 `VeneraEngine` 那套（带 `SimpleCookieJar`）。两套客户端互不相干 → 图片请求永远不带站点登录态 → 被图床当未授权请求拦成 HTML 页 → Coil 当「解码失败」静默吞掉，日志无痕。
  - 落地：
    1. 新增 `core/image/ImageCookies.kt`：全局只读查询（图片地址 → 该地址可用的 Cookie 头），`AppContainer` 创建源引擎时注册 `engine.cookieHeaderFor(url)`；
    2. `CoverDefaultsInterceptor` 在源没声明 `Cookie` 时兜底带上（封面与正文图共用这一条链路）；
    3. `SimpleCookieJar.loadForRequest` 补**父域继承**：原来只查 `store[url.host]` 精确匹配，站点在 `example.com` 上设的会话 Cookie 对 `images.example.com` 不生效。现按域名层级查找（父域在前、子域在后，同名以后者为准）。
  - 涉及：`core/image/ImageCookies.kt`（新）、`core/image/CoverDefaultsInterceptor.kt`、`source/venera/VeneraEngine.kt`、`di/AppContainer.kt`。

- [x] **59. 修：读超时重试从未生效 + 空图片地址被当成「有图」** ✅ v1.9.2.8
  - `VeneraEngine.isTransient()` 里 `SocketTimeoutException` 那一支是**死代码**：它是 `InterruptedIOException` 的子类，先被「用户主动取消 / callTimeout 不重试」那条吞掉，于是读超时永远不重试。真机现象：`GET 10004ms 19 字符 [失败]`，19 字符正是 `{"error":"timeout"}`。修法：先判 `SocketTimeoutException` → 可重试；再把超时重试单独限到 2 次（3 次 × 10s 会顶穿 search 的 `CALL_TIMEOUT_MS` 30s）。
  - `VeneraSourceAdapter.content` 的 `images` 原来只过滤非字符串元素，空串会留下 → 数组非空 → 跳过「0 张图」判定 → 到阅读页被 `filter { it.isNotBlank() }` 滤成 0 张，既不报错也不出图。现在在源头剔除空串。
  - 涉及：`source/venera/VeneraEngine.kt`、`source/venera/VeneraSourceAdapter.kt`。

- [x] **60. 修：源码补丁表按裸名索引、运行时传带前缀 id，补丁从未生效** ✅ v1.9.2.8
  - 现象：jcomic 章节 `content images=27` 但阅读页一张图都不出；探针对同一话返回 27 条**真实**地址，真机却是 0 张（v1.9.2.8 加了空串过滤后直接变 `images=0`）。
  - 根因：`SourceRepairs.CODE_FIXES` 的键是裸名（`"jcomic"`），而 `VeneraEngine.putSource(key, code)` 传进来的 `key` 是 `VeneraSourceId` 推导出的**带前缀 id**（`"venera_jcomic"`）。`CODE_FIXES[key]` 直接返回 null → 补丁在真机上**一次都没应用过**，`img.attributes["src"]` 全是空串。探针是按文件名取裸名跑的，所以一直正常 —— 这就是「自测 27 张、装机 0 张」的来源。同一处写法问题也导致 `FIXES`（包子漫画默认域名）的 `ensureSetting(key, …)` 写到了 `venera:setting:baozi:domains`，而运行时按 `venera:setting:venera_baozi:domains` 读，同样从未生效。
  - 落地：`VeneraSourceId` 新增 `bareName()` / `withPrefix()`；`patchCode` 先查 `CODE_FIXES[key]` 再查 `CODE_FIXES[bareName(key)]`；`applyAll` 写设置项前统一 `withPrefix`。
  - 教训：**宿主侧给源打的补丁，验证必须落在真机上**（或至少确认运行时 key 与补丁表 key 同源）。探针与真机的 key 推导路径不同，探针通过不等于装机通过。
  - 涉及：`source/venera/VeneraSourceId.kt`、`source/venera/SourceRepairs.kt`。

## 十一、文案与合规

- [x] **61. 清理更新日志里的站点 / 平台名（内容红线回溯）** ✅ v1.9.2.9
  - 背景：红线（2026-10-21 定）要求对外文案不得出现能定位到具体对象的名词，`CHANGELOG.md` 与 `AppVersion.kt` 的历史条目里仍残留约 40 处站点名。
  - 范围：`AppVersion.kt` 的应用内更新日志 + `CHANGELOG.md`；`README.md` 复扫本来就干净。
  - 做法：逐句改写而不是简单替换词 —— 保留技术信息（选择器、规则语法、接口字段、错误码、根因），把「某站点做了什么」改写成「某源 / 某站点 / 某平台」。典型几类：
    - 「修复 6 个失效 legado 源（6 个站点逐一点名）」→ 按症状归纳成「1 个章节倒序 / 1 个站点改版 / 1 个相对地址 / 其余 3 个引擎语法」；
    - 「（某站名）」式署名 → 「（某源）」；
    - 源修复表条目里连带的默认域名 / 备选域名 → 去掉域名，只留「默认主域名 403、备选域名正常」的事实；
    - 「5 个都叫某站名的源不会被误合」→ 「站点不同但同名的源不会被误合」。
  - 复查：`CHANGELOG.md` / `AppVersion.kt` / `README.md` 三份对外文案按 60+ 关键词全量扫描 0 命中；GitHub 上 174 个历史 Release 说明同步复查 0 命中（本轮另修 v1.9.2.3 的 `JCOMIC_TRAPS_` 与 3 个老版本残留）。
  - **保留项**：学术出版方名称与 DOI 前缀（Nature / Science / ACS 等）属于「订阅 + PDF 直链」功能的必要技术事实，未改写；开源技术组件名（Venera、legado、OkHttp、Coil…）按红线例外保留。
  - 涉及：`app/src/main/java/com/novelreader/core/version/AppVersion.kt`、`CHANGELOG.md`。

## 十二、源分组与搜索

- [x] **62. 源管理支持自主新建并编辑分组** ✅ v1.9.3.0
  - 现状：源管理页只有按源名 / 描述关键词推断的「智能分类」筛选（只读），既不能自己建组、改名、删组，也不能把源放进某个组。
  - 落地：`SourceInfo` / `SourceEntity` 新增 `groupName`，与自动推断的 `category` 完全独立（Venera 候选的分类是硬编码、`toDomain()` 还会回填自动分类，复用 category 会被冲掉）；Room 18→19 迁移加列。分组名清单走 `PreferencesManager` 的 `source_groups`（先建空分组再放源也不会丢），并纳入本地 / WebDav 备份；`SourceDao` 补单源 / 批量归类、改名、清空归属的 SQL，`SourceManager` 与 `SourceRepositoryImpl` 同步内存态 —— 重新解析规则、重复源覆盖、启动恢复三处都要把用户分组带过去。
  - UI：源管理页新增「分组」筛选行（全部 / 未分组 / 各组 / ＋新建），「管理」弹窗里新建、重命名、删除（删除只把源移回未分组，不删源）；源卡片和表格视图都能点分组标签归类，批量模式下可一次给多个源设组。分组筛选与原有的类型 / 格式 / 自动分类是叠加关系。
  - 涉及：`domain/model/SourceInfo.kt`、`data/model/SourceEntity.kt`、`data/database/{AppDatabase,SourceDao}.kt`、`core/preferences/PreferencesManager.kt`、`core/backup/BackupManager.kt`、`domain/repository/Repository.kt`、`data/repository/SourceRepositoryImpl.kt`、`source/manager/SourceManager.kt`、`ui/screens/source/{SourceManageScreen,SourceManageViewModel}.kt`、`ui/navigation/AppNavHost.kt`。

- [x] **63. 搜索支持用分组源进行搜索** ✅ v1.9.3.0
  - 现状：搜索页下拉只有「全部源 / 逐个源复选」，想按自己分好的一组搜只能一个个勾；而且在源管理页改完分组，搜索页的源列表还是进页面那一刻的快照。
  - 落地：`SourceFilterDropdown` 按 `SourceInfo.groupName` 派生分组，菜单顶部加「按分组搜索」，选一组 = 一次勾上组内全部**已启用**源，标题显示「分组：X」；底层 `searchWithProgress(sourceIds)` 本来就接受多源集合，无需改搜索接口。小说 / 漫画 / 影视 / 标签四个搜索 VM 改走 `SourceRepository.observeSources()` 的 Flow，分组归属与启停变更即时生效（接口给默认空流，测试 fake 不受影响）。
  - 顺带修：切换选源 / 分组时旧的 `loadMore()` 协程没被取消，会把上一组的 `pageResults` 经累加器混进新结果，还会扰乱 `repeatPages` 判到底；现在 `setSelectedSources` 里取消 `loadMoreJob`（小说另取消 `verifyJob`）、重置累加器与翻页状态。
  - 涉及：`ui/components/SourceFilterDropdown.kt`、`ui/screens/novel/NovelSearchViewModel.kt`、`ui/screens/comic/ComicSearchViewModel.kt`、`ui/screens/video/VideoSearchViewModel.kt`、`ui/screens/tag/TagSearchViewModel.kt`、`domain/repository/Repository.kt`。

- [x] **64. 同源站点变体源的地址规范化与一键归类** ✅ v1.9.3.0
  - 背景：真机上同一个小说站点被导入了三十多个变体源，其中若干个 `bookSourceUrl` 带 `[图片]` 前缀、「已校验 / 已整理」中文后缀，或干脆没写协议；宿主原来只裁 `#` 备注，`java.net.URI` 解析不出 host → `{{baseUrl}}/path` 模板、目录 / 正文相对地址、源级请求头按 host 注册（防盗链）一起失效，表现是「搜得到、点进去却没内容」。
  - 落地：新增纯函数 `SourceUrlNormalizer`（裁标记 / 中文后缀 / 补协议 / 校验 host / 取根域），`LegadoSourceAdapter.baseUrl`、`SourceManager.toSourceInfo`、`SourceDedupe.urlKey` 三处统一口径；规范化不出合法域名时退回原值，保证不比修复前更差。单测覆盖真机上见到的全部脏写法。
  - 顺带：分组管理弹窗加「把当前筛选的 N 个源建为一组并归入」—— 搜索框筛出这一批变体后一键归类，就能在搜索页直接「按分组搜索」选中整组。
  - 涉及：`core/util/SourceUrlNormalizer.kt`（新）、`core/util/SourceDedupe.kt`、`source/legado/LegadoSourceAdapter.kt`、`source/manager/SourceManager.kt`、`ui/screens/source/SourceManageScreen.kt`、`app/src/test/java/com/novelreader/SourceUrlNormalizerTest.kt`（新）。

## 十三、分组体系与搜索体验（v1.9.4.0）

- [x] **65. 自动推断的源类别也变成分组** ✅ v1.9.4.0
  - 现状：源管理里按源名 / 描述关键词推断的「智能分类」是独立一层只读筛选，跟用户自建分组互不通用；搜索页只能按自建分组搜。
  - 落地：`SourceGroups` 新增 `AUTO_PREFIX = "分类·"` / `autoOf()` / `allOf()` / `isAutomatic()`，把类别展开成只读「自动分组」（只收已启用源、空组不出现）；源管理分组行新增自动组 chips，与原类别行**共用同一个 `selectedGroup`**（类别行 selected/onSelect 双向映射，点哪边都同步高亮）；自动组不进 `PreferencesManager` 的名字清单，也就不出现在重命名 / 删除列表里，不会被误编辑。搜索下拉新增「按自动分类搜索」小节，标题显示「分类：X」。
  - 涉及：`core/util/SourceGroups.kt`、`ui/components/SourceFilterDropdown.kt`、`ui/screens/source/SourceManageScreen.kt`。

- [x] **66. 修：小说搜索搜着搜着结果变少、然后又一直加载** ✅ v1.9.4.0
  - 真机复现：从搜索历史搜一本书，45 秒只跑到 159/2434 源，之后页面连续 15 秒以上一直显示「正在加载更多…」。
  - 三个叠加原因：① `ContentRepositoryImpl` 在「最后一个源返回」和「最终排序收尾」时各 emit 一次 `isSearching=false`，`NovelSearchViewModel.search()` 的 collect 里那个收尾分支跑了两遍（累加器 reset 两次、`verifyResults` 被 cancel 后重启）；② `verifyResults` 剔除 0 章结果时只改 `_state.results`，没同步 `resultsAcc`，下次 `loadMore()` 又把死链写回来 → 条数忽多忽少；③ `SearchLoadMoreFooter` 把 `loading` 放进 `LaunchedEffect` 的 key，翻完一页 `true→false` 就立刻再触发一次 `onLoadMore()`，形成永不停歇的自动翻页。
  - 落地：小说 VM 改在 `onCompletion` 里只收尾一次；`SearchResultMerge.Accumulator` 新增 `removeByKey()`，校验剔除时同步调用；页脚改为只在 `hasMore` 变化时自动补一页，后续交给列表触底哨兵。顺带把最终进度的 `searchedCount` 改成实际参与搜索的源数。
  - 涉及：`data/repository/ContentRepositoryImpl.kt`、`core/util/SearchResultMerge.kt`、`ui/components/SearchLoadMoreFooter.kt`、`ui/screens/novel/NovelSearchViewModel.kt`。

- [x] **67. 同站点源限流 + 目录为空自动换源（同源变体源的实效优化）** ✅ v1.9.4.0
  - 背景：上一版 #64 只把带标记的 `bookSourceUrl` 清洗成合法地址，用户在真机上点开搜索历史里的书，仍然「搜得到、目录 0 章、正文读不了」，等于没解决可读性问题。进一步实测发现换源面板也要在 2434 个源里全量搜（20 秒才 85 个），根子是同一站点几十个新旧变体把并发槽和 45 秒整体时限吃光。
  - 落地：新增纯逻辑 `SourceSiteLimiter`（`interleave()` 按 `SourceUrlNormalizer.rootDomain` 分组做站点轮转、`limit()` 可选截断同站变体、无站点源各自独立），`ContentRepositoryImpl.searchWithProgress` 仅在 `sourceIds == null`（全部源）时启用**交错排序**，默认一个源都不删；设置项 `KEY_SEARCH_SITE_LIMIT` 默认 0（只交错），>0 才截断；默认并发 6→12、上限 24；手动选单源 / 多选 / 分组完全不干预。`NovelDetailViewModel` 在目录为空时自动搜同名书并试前几个候选的目录，找到可读源就在当前页就地切换并提示，25 秒 / 单候选 6 秒双重超时，找不到保持原提示。
  - **中途踩过的坑**：第一版默认「每站只留规则最完整的 2 个」，真机一搜结果从 4 条掉到 0 条 —— 「规则更长」不等于「能出结果」，把还能返回搜索结果的老变体挤掉了。改成只交错排序、不删源后恢复。
  - 涉及：`core/util/SourceSiteLimiter.kt`（新）、`core/preferences/PreferencesManager.kt`、`data/repository/ContentRepositoryImpl.kt`、`ui/screens/settings/{SettingsScreen,SettingsViewModel}.kt`、`ui/screens/novel/NovelDetailViewModel.kt`、`app/src/test/java/com/novelreader/SourceSiteLimiterTest.kt`（新）。

## 十四、源检测与首页缓存（v1.9.5.0）

- [x] **68. 源可用性检测可随时停止 + 实时标注** ✅ v1.9.5.0
  - 现状：`testSources()` 直接用 `viewModelScope.launch` 起任务，没有 Job 句柄，跑了就停不下来；结果写进局部 map，`joinAll()` 之后才一次性 `_testResults.value = ...`，所以卡片在整轮结束前只显示「检测中」，出不了「可用 / 失效」。
  - 落地：`SourceManageViewModel` 持有 `testJob`，新增 `stopTesting()`（cancel + 清检测中标记 + 保留已完成结果 + 提示）；每个源测完就在 IO 线程把最新快照推给 `_testResults`（100ms 节流，收尾强制全量刷一次），`_unreadable` 也实时更新；重新检测只清本轮筛选范围内的旧标注，按分组分批检测互不干扰。
  - 真机踩坑：`adapter.test()` 里的网络请求不响应协程取消，光 `job.cancel()` 后点完停止，已发出的请求回来仍会把结果写进去（实测停止 9 秒后失效数从 60 自己涨到 62）。加 `@Volatile testGeneration` 轮次守卫：停止时自增，排队中的源直接跳过、在途结果回来一律丢弃；`finally` 也只在 gen 匹配时复位，避免旧任务清掉新一轮状态。
  - UI：检测中按钮变「停止检测」（红色），顶部文案改为「正在检测 x/N · 已发现 X 个失效」；进度条沿用。
  - 涉及：`ui/screens/source/{SourceManageViewModel,SourceManageScreen}.kt`。

- [x] **69. 修：切回首页推荐每次都要重新联网加载** ✅ v1.9.5.0
  - 根因：推荐内容有磁盘缓存（`VideoHomeCache` + `FeedCachePayload`），但 `saveFeedCache()` 与 `hydrateFeedFromCache()` 都要求 `enumerated * 2 >= 当前启用源数`。本意是拦「冷启动源还没恢复完只枚举到 1 个源」的残缺计划，但源一多（真机 2700+），枚举受全局时限限制本来就覆盖不全 → 缓存**永远写不进去、也读不出来**，每次进首页只能 `loadFeed()` 重新联网。另外源集严格相等校验也太脆，启停几个源就作废。
  - 落地：判据抽成纯逻辑 `core/util/FeedCachePolicy.kt` —— 只按绝对下限 `MIN_COVERED_SOURCES = 5` 拦明显残缺；源集变化在 `max(20, 当前源数 / 20)` 内视为新鲜，超了也**不判废**，改为先上屏旧内容并标 `stale=true`（顶栏显示「缓存」，下拉刷新后清除），避免每次进首页白等 2400+ 源的全量枚举。保存与回填共用同一套判据，回填成功 / 失败各打一行不含对象名的日志。补 `FeedCachePolicyTest`（大源库部分枚举可用、小变动不陈旧、大变动可复用但陈旧、冷启动 1 个源判废、小库全覆盖可用等）。
  - 涉及：`core/util/FeedCachePolicy.kt`（新）、`ui/screens/common/{HomeViewModel,FeedContent}.kt`、`app/src/test/java/com/novelreader/FeedCachePolicyTest.kt`（新）。

## 十五、小说模块全面优化（参考 legado-with-MD3）
> 需求（用户提出，2026-11-17）：参考 `github.com/HapeLee/legado-with-MD3` 源码，对**小说阅读 / 小说源解析 / 小说页面**全面优化，先列清单不写码。
> 参考项目定位：Legado 的 Material Design 3 重构分支，可借鉴重点在 `feature/reader/core`（模块化排版/手势/翻页体系）、`ui/theme`（主题引擎 + 动态取色）、阅读记录与书源规则体系（`data/entities/readRecord/*`、`data/entities/rule/*`）。
> 现状澄清：本地**已用 MD3**（`ui/theme/Theme.kt`）、**「隐藏成人内容」开关已完整落地** —— 以下清单聚焦真实差距，不重复造轮子。
> 优先级：`P0` 最高 / `P1` 中 / `P2` 低（可选打磨）。

### 15.1 小说阅读部分

- [x] **A1（P0）排版引擎独立成类（分页/测量/行布局解耦）** ✅ 已落地（ReaderPaginator + ReaderLayoutMath + PageCache，31 测）
  - 参考：`feature/reader/core/layout/ReaderPaginator.kt`、`ReaderLayoutMath.kt`。
  - 现状：`buildReaderText` + `TextMeasurer` 二分测量塞在 3019 行的 `NovelReaderScreen.kt` 里。
  - 涉及：新建排版引擎类，从 `ui/screens/novel/NovelReaderScreen.kt` 抽离。

- [x] **A2（P0）中文断行 + 标点避头尾** ✅ 已落地（新建 `core/text/ChineseLineBreaker.kt` 并接入 `paginateByMeasurement.naturalCut`；18 个单测覆盖）
  - 参考：`feature/reader/core/layout/ChineseLineBreaker.kt`。
  - 现状：无，换行靠系统默认，标点可能落在行首/行尾。
  - 涉及：排版引擎的断行环节。

- [x] **A3（P0）真·仿真翻页（卷曲/阴影透视）替代纯平移** ✅ 已落地（`CanvasPagerNovel` 按 `pageType` 真正分发；仿真=装订边横向压缩+自由边渐变阴影，覆盖=层叠滑入，无动画=瞬切）
  - 参考：`feature/reader/components/ioscurl/*`、`googlecurl/*`、`core/transition/PageCurlGeometry.kt`。
  - 现状：`PageTransform.simulate()` 实为纯平移（源码注释已标明降级实现）。
  - 涉及：`ui/screens/novel/NovelReaderScreen.kt`。

- [x] **A4（P1）多套翻页实现合并去重（现 5 套并存）** ✅ 已落地（实际生效三支按 `pageType` 分发；已删除零调用的 `HorizontalPagerNovel`/`HorizontalWindowNovel`/`WindowPageSlot` 共 796 行死代码，compileDebug 通过）
  - 参考：统一 `feature/reader/ReaderCanvasSurface.kt` 绘制层。
  - 现状：Scroll / HorizontalPager / HorizontalWindow / Canvas / Vertical 五套重复维护。
  - 涉及：`ui/screens/novel/NovelReaderScreen.kt`。

- [x] **A5（P1）自动翻页策略 + 速度档位** ✅ 已落地（`core/reader/ReaderAutoPagePolicy.kt` + `KEY_NOVEL_AUTO_PAGE_SPEED` + VM Flow + 三支阅读页接入 + **设置页/阅读菜单 chips**；9 个单测）
  - 参考：`core/transition/ReaderAutoPagePolicy.kt`、`ReaderPageTurnSpeed.kt`。
  - 现状：仅有固定间隔自动翻页。
  - 涉及：`ui/screens/novel/NovelReaderMenu.kt`、`core/preferences/PreferencesManager.kt`。

- [x] **A6（P2）残页/半页智能处理** ✅ 已落地（半页策略 <14% MERGE_UP / 14~28% KEEP_CENTERED；末页 KEEP_CENTERED 视觉接线已完成）
  - 参考：`core/navigation/ReaderPartialPagePolicy.kt`。
  - 现状：无，末页体验粗糙。
  - 涉及：排版引擎 + `NovelReaderScreen.kt`。

- [x] **A7（P1）正文长按选词（复制/搜索/翻译/字典）** ✅ 已落地（长按 ≥420ms 选中按下处的词 + 半透明高亮 + 底部「复制/取消」；**搜索/翻译/字典菜单项未接**，当前只提供复制）
  - 参考：`feature/reader/core/selection/ReaderSelection*.kt` 系列。
  - 现状：无。
  - 涉及：`ui/screens/novel/NovelReaderScreen.kt`。

- [x] **A8（P1）手势策略化：点击分区可配 + 下拉加书签 + 手柄翻页** ✅ 已落地（ReaderGesturePolicy 接入 Canvas 点击分区判定、手柄翻页不劫持音量键；本轮补：三区左右宽度比例可在阅读菜单设置（10%~60%）、顶部下拉加书签可开关并按 shouldPullBookmark 判定，3 新偏好键 + VM + 菜单 UI 全接线，compileDebug 通过）
  - 参考：`core/gesture/ReaderTapAction.kt`、`PullBookmarkGesture.kt`、`ReaderGestureSettingsPolicy.kt`。
  - 现状：硬编码连点/拖拽；参考项目 README 明确支持手柄上下翻页。
  - 涉及：`NovelReaderScreen.kt`、`core/preferences/PreferencesManager.kt`。

- [x] **A9（P2）阅读状态提示行（电量/时间/进度/章节）** ✅ 已落地（`ReaderChapterStatusBar` 新增 `trailingInfo`，阅读页传「HH:mm · 当前页/总页」，30 秒刷新一次）
  - 参考：`core/model/ReaderTipRowLayout.kt`、`ReaderTipValue.kt`。
  - 现状：仅基础进度栏。
  - 涉及：`ui/screens/novel/NovelReaderMenu.kt`。

- [x] **A10（P2）正文图片段落支持（插图）** ✅ 已落地（ReaderImageParser 纯逻辑 + 阅读页独立图片卡片，Coil/BitmapFactory 降级）
  - 参考：`core/model/ReaderImageDrawLayout.kt`、`ReaderImageCachePolicy.kt`。
  - 现状：纯文本。
  - 涉及：排版引擎 + `NovelReaderScreen.kt`。

- [x] **A11（P2）字符级样式（下划线/强调/文字背景）** ✅ 已落地（InlineStyleParser，支持转义+嵌套）
  - 参考：`core/style/ReaderCharacterStyle.kt`、`ReaderEmphasisUnderlineRun.kt`、`ReaderTextBackgroundRun.kt`。
  - 现状：无。
  - 涉及：排版引擎 + `NovelReaderScreen.kt`。

- [x] **A12（P1）朗读逐句跟随高亮** ✅ 已落地（ReaderSentenceCursor + ViewModel 句下标 + Canvas 高亮）
  - 参考：`core/readaloud/ReaderVisibleTextPositionPolicy.kt`。
  - 现状：有 TTS（`core/tts/TtsController.kt`），无逐句跟随高亮。
  - 涉及：`core/tts/`、`NovelReaderScreen.kt`。

- [x] **A13（P2）无障碍 TalkBack 语义** ✅ 已落地（阅读页根 Box contentDescription）
  - 参考：`core/semantic/ReaderSemanticContract.kt`、`core/accessibility/ReaderAccessibilityPolicy.kt`。
  - 现状：无。
  - 涉及：`NovelReaderScreen.kt`。

- [x] **A14（P0）阅读记录时间轴 + 章节维度统计** ✅ 已落地（ReadingStats + 历史页时间轴/统计头/趋势条）
  - 参考：`data/entities/readRecord/*`（ReadRecord / Detail / Session / TimelineDay / TimeTotals）、`domain/usecase/readRecord/GetReadRecordOverviewUseCase.kt`。
  - 现状：仅有阅读时长累计，无时间轴 / 章节维度统计。参考项目 README 列为独有特性。
  - 涉及：新建 readRecord 数据层 + UI（`ui/screens/` 下新增页面）。

- [x] **A15（P1）预测性返回 + 封面共享元素转场** ✅ 部分落地（Manifest 启用 enableOnBackInvokedCallback 系统预测性返回；详情页→阅读页加缩放淡入 morph 转场。完整跨页共享元素因需改造全站列表卡片、风险过高暂未做，以缩放转场近似，compileDebug 通过）
  - 参考：`core/ui/morph/BookCoverMorphAnchors.kt`、`BookMorphState.kt`；参考项目 README 明确支持预测性返回手势与共享元素动画。
  - 现状：无。
  - 涉及：`ui/navigation/AppNavHost.kt`、详情页 → 阅读页转场。

- [x] **A16（P1）长章排版绘制性能（分页缓存）** ✅ 已落地（LRU 12 章，key 含全部排版参数）
  - 参考：`feature/reader/ScrollPageDrawCache.kt`、`ReaderCanvasSurface.kt`。
  - 现状：长章可能卡顿。
  - 涉及：排版引擎 + `NovelReaderScreen.kt`。

### 15.2 小说源解析

- [x] **B1（P0）JSON/JS 适配器容错增强（异常分类/编码探测/JSONP）** ✅ 已落地（异常分类日志 + 逐字段 `runCatching` + `TextDecoding` 编码回退 + `UrlJoin` 地址补全）
  - 参考：`domain/usecase/GetChapterContentUseCase.kt`、`domain/model/BookContentProcessEngine.kt`。
  - 现状：`source/parser/JsonSourceAdapter.kt` 用 `rule ?: return emptyList()` 简单吞错，无细粒度异常分类。
  - 涉及：`source/parser/JsonSourceAdapter.kt`、`JsSourceAdapter.kt`、`source/engine/HtmlSelectorEngine.kt`。

- [x] **B2（P0）规则语法对齐 legado 全套** ✅ 已落地（LegadoRuleBridge 补多级@/##/||/%%/{{}}/js桥接，13 测；补修 hasAdvanced 漏计 hasChain，多级@链现在会触发桥接）
  - 参考：`data/entities/rule/*`（SearchRule / BookInfoRule / TocRule / ContentRule / ExploreRule / ReviewRule）。
  - 现状：本地**仅 legado 适配器完整**（`source/legado/LegadoRuleEngine.kt` 2018 行），自研 JSON/JS 源规则偏弱。
  - 涉及：`source/parser/JsonSourceParser.kt`、`JsSourceParser.kt`、`source/engine/JsonRuleParser.kt`。

- [x] **B3（P0）JS 执行全链路超时 + 死循环防护** ✅ 已落地（7 处调用切带超时接口，15s）
  - 现状：仅 `JsSourceAdapter.test()` 包了 15s，`core/js/SourceJsEngine.kt` 的 `callFunction` 无超时，恶意/死循环 JS 源可卡调用线程。
  - 涉及：`core/js/SourceJsEngine.kt`。

- [x] **B4（P1）源格式嗅探健壮化（现为字符串启发式）** ✅ 已落地（`SourceValidator` 加 BOM/包裹引号规范化 + Gson 严格解析优先判定 JSON + JS 特征收窄）
  - 参考：`data/entities/BookSourcePart.kt` 结构化。
  - 现状：`source/loader/SourceValidator.kt` 靠 `content.contains("function")` / `startsWith("{")` 等特征，畸形源易误判。
  - 涉及：`source/loader/SourceValidator.kt`。

- [x] **B5（P0）书源健康检测 / 失效自动标记** ✅ 已落地（`SourceHealthChecker` + 源管理页「正常/偏慢/失效」徽标 + 检测摘要「正常 x · 偏慢 y · 失效 z」；复用既有 `testSources` 计时，不重复请求）
  - 参考：`domain/usecase/BookSourceCheckUseCases.kt`、`data/repository/CheckSourceSettingsRepository.kt`。
  - 现状：靠网络试探 + `SourceErrorLog`，无体系化检测。
  - 涉及：`ui/screens/source/SourceManageViewModel.kt`、`core/source/SourceErrorLog.kt`。

- [x] **B6（P1）正文质量检查（空章/广告残留/乱码）** ✅ 已落地（`ContentQualityChecker` + `ContentRepositoryImpl.content()` 接入：`stripAdTail` 去尾部广告、低质量记日志/记账但不中断；漫画/视频走 `novelText == null` 短路）
  - 参考：`domain/usecase/CheckBookContentQualityUseCase.kt`。
  - 现状：无。
  - 涉及：`source/` 解析层 + `core/text/TextCleaner.kt`。

- [x] **B7（P2）规则订阅 / 子规则（便于 shuyuan 源持续更新）** ✅ 已落地（RuleSubscription + RemoteRuleSource）
  - 参考：`data/entities/RuleSub.kt`、`data/repository/RuleSubscriptionRepository.kt`。
  - 现状：无订阅机制。
  - 涉及：源管理页 + 源包体系。

- [x] **B8（P1）正文处理流水线化（净化→替换→高亮→段首）** ✅ 已落地（ContentPipeline + ContentPipelineConfigFactory + 仓储层接线）
  - 参考：`domain/model/BookContentProcessEngine.kt`、`ReplaceRule` / `HighlightRule` / `DictRule`。
  - 现状：`core/text/TextCleaner.kt`、`TextReplaceRules.kt`、`ChineseConverter.kt` 处理分散。
  - 涉及：新建正文处理引擎，统一三处调用。

- [x] **B9（P1）本地 TXT/EPUB 导入 + 智能目录识别** ✅ 已落地（EpubBookParser + ChapterDetector + LocalBookStore 接线）
  - 参考：`data/repository/LocalBookRepository.kt`、`TxtTocRule.kt`。
  - 现状：源均为网络源，本地书链路待确认。
  - 涉及：SAF 导入 + `source/` 新增本地适配器。

- [x] **B10（P2）聚合源包 / 分片源增强** ✅ 已落地（SourcePack shards v2，10 测；importPack 已消费 shards，按 orderedShards 优先级/健康度取一个健康分片并支持失败回退）
  - 参考：`data/entities/BookSourcePart.kt`。
  - 现状：`source/loader/SourcePack.kt` 有基础聚合包（`leimaoPack`），可扩展。
  - 涉及：`source/loader/SourcePack.kt`、`ui/screens/source/SourceManageViewModel.kt`。

- [x] **B11（P2）换源搜索结果复用与去重优化** ✅ 已落地（ChangeSourceDeduper 9 测；NovelReaderViewModel 换源身份键改用规范化 URL、合并按后到内容优先、0 章验证复用走 ReuseCache）
  - 参考：`domain/usecase/ChangeSourceSearchUseCase.kt`。
  - 现状：有换源，效率可提升。
  - 涉及：`ui/screens/novel/NovelReaderViewModel.kt`（换源逻辑）。

- [x] **B12（P2）错误日志 + 可视化诊断报告** ✅ 已落地（`SourceErrorLog.summarize()` + 源管理页「错误诊断(n)」弹窗：源名/次数/按 op 分类/时间/最近消息，可清空）
  - 现状：`core/source/SourceErrorLog.kt` 仅落日志，无诊断视图。
  - 涉及：源管理页新增诊断入口。

### 15.3 小说页面

- [x] **C1（P0）主题引擎升级：动态取色 + 封面取色** ✅ 已落地（`ThemeEngine` 种子色配色 + `ImageSeedColorExtractor` 封面主色 + `NovelReaderTheme(colorScheme=)` 可选参数 + `MainActivity` 根接线 + 设置页「动态取色」开关与「从封面取色」）
  - 参考：`ui/theme/ThemeEngine.kt`、`ThemeResolver.kt`、`ImageSeedColorExtractor.kt`、`CustomColorScheme.kt`。
  - 现状：`ui/theme/Theme.kt` 为基础 MD3，无动态取色（`theme` 章节已有 #48 主题设置需求，本项为其底层能力）。
  - 涉及：`ui/theme/`、`ui/screens/settings/SettingsScreen.kt`。

- [x] **C2（P2）多主题风格切换（MD3 + 扩展风格）** ✅ 已落地（3 套配色风格预设：标准/暖色/冷色，明暗各一套；theme_style 偏好 + 设置页 FilterChip 切换，MainActivity 注入 NovelReaderTheme，动态取色关闭时即时生效，compileDebug 通过）
  - 参考：`MiuixTheme.kt` / `CouiTheme.kt` / `MochiTheme.kt`（COUI 复刻 ColorOS、Miuix 复刻 HyperOS、Mochi 软弹跟手）。
  - 现状：单一风格。
  - 涉及：`ui/theme/`。

- [x] **C3（P1）平板/大屏自适应布局** ✅ 已落地（AdaptivePadding 工具：>600dp 大屏把内容限宽 900dp 居中、手机无变化；已应用到搜索页与详情页根布局。阅读页 Canvas 排版自有测量逻辑未套用以免回归，compileDebug 通过）
  - 参考：`ui/theme/AdaptivePadding.kt`、`AppDensity.kt`；参考项目 README 明确针对平板端专门优化。
  - 现状：无专门适配。
  - 涉及：各页面根布局 + `ui/theme/`。

- [x] **C4（P1）独立小说书城页（榜单/分类导航）** ✅ 已落地（NovelBookCityScreen + 路由，复用 HomeFeedPlan）
  - 参考：`ui/book/explore/*`、`feature/explore/*`。
  - 现状：并入通用 `ui/screens/common/HomeScreen.kt`（推荐/发现/书架），靠 `FeedContent.kt` 栏目下拉 + `ExploreScreen.kt` 承担，无独立书城。
  - 涉及：新建小说书城页 + 路由（`ui/navigation/Routes.kt`、`AppNavHost.kt`）。

- [x] **C5（P2）首页模块可配置** ✅ 已落地（推荐页顶栏「模块」入口 + HomeModuleConfigDialog 逐排开关；偏好 home_hidden_rows 持久化，HomeViewModel build 后过滤 rows/categories，立即生效，compileDebug 通过）
  - 参考：`data/entities/HomepageModule.kt`、`data/repository/HomepageModulesRepository.kt`。
  - 现状：`core/util/HomeFeedPlan.kt`（214 行）固定编排。
  - 涉及：`HomeFeedPlan.kt`、`HomeViewModel.kt`。

- [x] **C6（P1）智能伴生分组（已读/未读自动归类）** ✅ 已落地（`BookshelfAutoGroup` + 书架「全部/在读 N/未读 N/已读完 N」chips，与类型/搜索/排序叠加；空组 disabled）
  - 参考：`data/repository/BookshelfAutoGroupRepository.kt`、`BookshelfAutoGroupPromptRepository.kt`；参考项目 README 独有特性。
  - 现状：仅手动分组。
  - 涉及：`ui/screens/bookshelf/BookShelfViewModel.kt`。

- [x] **C7（P1）书籍备注 / 知识卡** ✅ 已落地（`book_notes` 表 Room v20 + `BookNoteRepository` + 详情页备注条与编辑弹窗；备注 key = FNV-1a 64 位(sourceId+itemId)，恒为负以避免撞 books 自增主键）
  - 参考：`data/entities/BookKnowledge.kt`、`BookMarking.kt`；参考项目 README 独有特性「书籍备注」。
  - 现状：无。
  - 涉及：书籍详情页新增备注入口 + 数据层。

- [x] **C8（P2）自定义封面 / 换肤** ✅ 已落地（CustomCoverStore 私有目录 + JSON 索引；详情页长按封面从相册选图覆盖、"恢复封面"还原；Coil 优先加载本地封面，compileDebug 通过）
  - 参考：`ui/book/changecover/*`、`domain/gateway/CoverSettingsGateway.kt`。
  - 现状：无。
  - 涉及：`NovelDetailScreen.kt` + 图片加载链路。

- [x] **C9（P2）书籍冲突检测 / 去重** ✅ 已落地（纯逻辑 BookConflictDetector 10 测；书架顶栏「去重」入口 + ConflictDetectDialog 每组选保留项，确认后走 removeBatch 连缓存与进度一并清；按类型分组检测，避免跨类型误判）
  - 参考：`domain/usecase/FindBookshelfConflictUseCase.kt`、`ui/book/conflict/*`。
  - 现状：基础去重。
  - 涉及：`ui/screens/bookshelf/BookShelfViewModel.kt`、`ui/screens/bookshelf/BookShelfScreen.kt`、`ui/screens/bookshelf/ConflictDetectDialog.kt`（新）。

- [x] **C10（P1）发现页跨源聚合 + 源选择面板** ✅ 已落地（ExploreScreen 源选择面板 + 内存态多选 + 跨源去重）
  - 参考：`feature/explore/ExploreSourceSelectSheet.kt`、`domain/gateway/ExploreBooksGateway.kt`。
  - 现状：`ui/screens/novel/ExploreScreen.kt` 有聚合，交互可增强。
  - 涉及：`ExploreScreen.kt`。

- [x] **C11（P2）搜索体验细化（范围/历史/筛选）** ✅ 已具备（历史/源筛选/模糊/宫格列表/分页）；本轮补结果摘要条（条数 + 覆盖源数），compileDebug 通过
  - 参考：`ui/book/search/*`、`data/dao/SearchBookDao.kt`。
  - 现状：`NovelSearchScreen.kt` / `NovelSearchViewModel.kt` 已具备，可打磨。
  - 涉及：`ui/screens/novel/NovelSearch*.kt`。

- [x] **C12（P2）正文搜索独立页** ✅ 决定不做（ContentSearchScreen + Engine 组件已落地、8 测；但独立页要求预先组装全书正文，而阅读页只持有当前章，接线需走 NavCache 传全文。现有 `ContentSearchPanel` 覆盖层已自带异步全书搜索 + 进度、能力更强，保留覆盖层、不接独立页路由）
  - 参考：`ui/book/searchContent/*`。
  - 现状：嵌在 `NovelReaderMenu.kt` 菜单内。
  - 涉及：新建搜索页 + 路由。

- [x] **C13（P2）详情页信息增强（标签/作者/相关推荐）** ✅ 已落地（标签点击跳搜索/作者行/相关推荐）
  - 参考：`ui/book/info/*`、`assets/web/help/md/relatedBooksHelp.md`。
  - 现状：`NovelDetailScreen.kt` 基础详情。
  - 涉及：`NovelDetailScreen.kt` / `NovelDetailViewModel.kt`。

- [x] **C14（P1）目录页增强（已读标记/章节跳转）** ✅ 已落地（已读标记 + 章节跳转输入）
  - 参考：`ui/book/toc/*`。
  - 现状：`NovelReaderMenu.kt` 内基础目录。
  - 涉及：`NovelReaderMenu.kt`。

- [x] **C15（P1）巨型设置页拆分（1912 行）** ✅ 部分落地（把共享组件/对话框/格式化函数/主题预设拆到新文件 SettingsScreenParts.kt，主文件从 2013 行降到 1539 行，不改变功能，compileDebug 通过；主函数按分区再拆因约 100 个状态高度耦合、风险过高暂不做）
  - 参考：`feature/settings` 分片组织。
  - 现状：`ui/screens/settings/SettingsScreen.kt`（1912 行）+ `SettingsViewModel.kt`（1436 行）+ `HomeViewModel.kt`（2198 行）体量过大。
  - 涉及：按分区拆文件，不改功能。

- [x] **C16（P2）新用户引导页** ✅ 已落地（OnboardingScreen 3 页介绍核心能力 + 跳过/上一步/下一步/开始使用；PreferencesManager onboarding_done 首启标记；AppNavHost 首启自动跳引导页，完成写标记后回首页，compileDebug 通过）
  - 参考：`feature/onboarding/*`。
  - 现状：无。
  - 涉及：新建引导页 + 首启标记（`PreferencesManager.kt`）。

### 十五章补充：夜间模式与顶栏修复（2026-11-17 完成，待发版）
- [x] **夜间模式三连修**：① 全局夜间 ↔ 小说页夜间双向同步（`setDarkThemeMode`/`setNovelNight` 同一事务互写 + App 启动 `reconcileNightModes` 对齐老数据）；② 8 个裸容器页面（小说/漫画/视频详情、3 搜索页、VideoChannel、Explore）铺 `colorScheme.background` 并给裸 Text 补 `onSurface`，修复「夜间开但页面白底 / 简介黑字看不见」；③ 11 个 Scaffold 页 TopAppBar 显式 `windowInsets = WindowInsets.statusBars`，修复标题压状态栏、图标点不到。
  - 验证：compileDebug + assembleRelease + 全量单测通过；真机确认详情页深色、简介可读、双向同步、顶栏 bounds y=59→159。
- [x] **听书面板**（对应用户反馈）：阅读页「听书」按钮由盲切开关改为面板（开始/暂停/继续/停止 + 语速），系统 TTS 按段落续播实现真暂停；真机验证面板可见。

## 十六、漫画模块全面优化（参考 venera 官方源码）
> 需求（用户提出，2026-11-17）：参考 `github.com/venera-app/venera` 官方源码，对**漫画阅读 / 漫画源解析 / 漫画预览 / 漫画页面**全面优化，先列清单不写码。
> 参考项目：Venera 官方 Flutter 客户端（409 文件）。可借鉴重点：`lib/pages/reader/*`（6 档阅读模式、手势、图片加载）、`lib/pages/comic_details_page/*`（缩略图/封面预览）、`lib/foundation/comic_source/parser.dart`（源协议解析）、`lib/network/images.dart`（图片进度流）、各功能页。
> 现状校准（避免重复造轮子）：本地 **Venera 全栈适配已完成**（TODO #53~#60：UA / JSON 体 / 惰性解析 / 重试 / 源码补丁 / Cookie / 空 epId / 读超时 / 补丁 key）；图片 Cookie+Referer+防盗链、镜像回退、封面补全 `CoverUrl.resolve`、legado 漫画源、分类标签体系、搜索加载更多、分卷目录、批量离线缓存均已落地 —— 以下清单不重复列这些。
> 优先级：`P0` 最高 / `P1` 中 / `P2` 低（可选打磨）。

### 16.1 漫画阅读器

- [x] **D1（P0）阅读模式扩到 6 档（连续/画廊 × 上下/左右/右左）** ✅ 已落地（新增 `ComicMode` 六档枚举：连续上下 / 左→右翻页 / 右→左翻页 / 连续左→右 / 连续右→左 / 上下翻页；`ContinuousReader` 承接连续方向模式，`comic_reader_mode` 设置项 + 阅读页菜单「模式」共用）
  - 参考：`lib/pages/reader/scaffold.dart`（`ReaderMode.continuousTopToBottom` / `galleryTopToBottom` / `continuousLeftToRight` / `galleryLeftToRight` / `galleryRightToLeft` / `continuousRightToLeft`）。
  - 现状：`ComicReaderScreen.kt` 仅 `pageMode 0=上下滚动 / 1=左右翻页` 两档。
  - 涉及：`ui/screens/comic/ComicReaderScreen.kt`、`core/preferences/PreferencesManager.kt`。

- [x] **D2（P0）页内进度持久化（重进回到上次那一页）** ✅ 已落地（复用 `ProgressEntity.pageIndex`，无迁移；连续模式用 `snapshotFlow(firstVisibleItemIndex).distinctUntilChanged()` 上报当前页，恢复完成前不上报避免被 `scrollToItem(0)` 的过渡值覆盖；退出阅读页用 `finalSaveScope` 再落一次盘，避开 `onDispose` 后 `viewModelScope` 被取消）
  - 参考：`lib/pages/reader/images.dart` 的 `_handleJumpToLastPage`。
  - 现状：`ComicReaderViewModel.saveProgress()` 只存章节级（chapterUrl/chapterIndex），`_currentPage` 为内存态、`init()` 后归 0。
  - 涉及：`ui/screens/comic/ComicReaderViewModel.kt`、`data/` 进度 DAO（新增页内索引列 + Room 迁移）。

- [x] **D3（P0）漫画书签（章节内任意页打点）** ✅ 已落地（按章存 `pageIndex`，阅读页顶栏书签开关 + 设置面板内「本话书签」列表，点击跳页、× 删除）
  - 参考：`lib/foundation/favorites.dart`、`image_favorites/*`。
  - 现状：无书签，VM 未注入 BookmarkRepository。
  - 涉及：`ui/screens/comic/ComicReaderViewModel.kt`、书签数据层（复用或扩展小说 BookmarkRepository）。

- [x] **D4（P1）阅读页目录抽屉（快速跳章/跳卷）** ✅ 已落地（阅读页顶栏「目录」弹抽屉，`ComicChapterVolume.groupByVolume` 分卷分组、当前话高亮、点击跳章）
  - 参考：`lib/pages/reader/chapters.dart`。
  - 现状：仅上一话/下一话条 + 菜单；分卷能力在 `ComicChapterVolume.kt`，但未做成抽屉。
  - 涉及：`ui/screens/comic/ComicReaderScreen.kt`。

- [x] **D5（P1）双击缩放分档（1.75x/2x，非固定 4x）** ✅ 已落地（双击循环 1× → 1.75× → 3× → 1×，以当次按下点为缩放锚点，三档循环可退回原始比例）
  - 参考：`lib/pages/reader/images.dart` `handleDoubleTap`（`photoViewController.getInitialScale * 1.75`）。
  - 现状：`ZoomableComicImage.kt` 双击固定放大到 `MAX_SCALE=4f`，无中段档位。
  - 涉及：`ui/screens/comic/ZoomableComicImage.kt`。

- [x] **D6（P1）长按图片菜单（保存/复制原图 + 长按放大 1.75x）** ✅ 已落地（长按弹菜单：放大查看 / 复制链接 / 保存原图 / 加入书架；保存走 `ComicImageSaver`，带该图请求头，相册可见）
  - 参考：`lib/pages/reader/gesture.dart` `copyImage` / `saveImage`、长按放大逻辑。
  - 现状：仅捏合 + 双击，无长按。
  - 涉及：`ui/screens/comic/ZoomableComicImage.kt`、`ComicReaderScreen.kt`。

- [x] **D7（P1）单/双页切换 + 右→左（日式漫画方向）** ✅ 已落地（`comic_pages_per_screen`：自适应 / 始终单页 / 始终双页；右→左由 D1 的 `GALLERY_RTL` / `CONTINUOUS_RTL` 承担，双页仅在非上下方向的画廊模式生效）
  - 参考：`lib/pages/reader/images.dart` 的 `imagesPerPage`、`galleryRightToLeft`、`reverse`。
  - 现状：有横屏双页（`comic_landscape_double_page`），无方向/单双页自由切换。
  - 涉及：`ui/screens/comic/ComicReaderScreen.kt`、`core/preferences/PreferencesManager.kt`。

- [x] **D8（P2）章末评论页作为阅读末页** ✅ 已落地（按「可选能力」实现：`WorkComment` + `SourceAdapter.comments()` 默认空 + 阅读页顶栏「评论」弹窗 `CommentsDialog`；源未提供接口时显示空态说明，不报错。未做成「阅读末页」——连续模式下把评论插在图片流末尾会干扰进度与预加载）
  - 参考：`lib/pages/reader/images.dart` `_buildChapterCommentsPage`、`showChapterCommentsAtEnd`。
  - 现状：无（需源提供评论 API）。
  - 涉及：`ui/screens/comic/ComicReaderScreen.kt`、源接口扩展。

- [x] **D9（P1）画面设置补全：背景色/间距/裁剪/常驻亮度** ✅ 已落地（背景黑 / 深灰 / 白，页间距 0 / 2 / 4 / 8dp，适配方式适应宽度 / 适应屏幕 / 裁剪填满，常驻亮度按遮罩实现；阅读页设置面板与设置页同时可调）
  - 参考：`lib/pages/settings/reader.dart`。
  - 现状：`SettingsScreen.kt` 漫画区仅翻页方式/预加载张数/仅 WiFi/边缘手势/加书架提示；亮度仅在默认关闭的边缘手势里。
  - 涉及：`ui/screens/settings/SettingsScreen.kt` + `SettingsViewModel.kt`、`ComicReaderScreen.kt`。

- [x] **D10（P2）预加载按"页数"精确缓存（当前页±N 页）** ✅ 已落地（改为「按屏幕数」语义：`comic_preload_screens` 0 关闭 / 1~4 屏；连续模式用 `listState.layoutInfo.visibleItemsInfo.size`、画廊模式用 `doublePage ? 2 : 1` 把屏换算成张数，长条图与大图并排都能对上；开启后覆盖原「张数」档位）
  - 参考：`lib/pages/reader/images.dart` `cache()` / `_cachePage`、`preCacheCount`。
  - 现状：章内 N 张 + 向后 N 话（`comic_preload_count` / `comic_preload_chapters`）。
  - 涉及：`ui/screens/comic/ComicReaderViewModel.kt`。

- [x] **D11（P2）状态栏/页码/时钟电量独立开关** ✅ 已落地（页码常驻、时钟 + 电量常驻、系统状态栏显示三个独立开关；状态栏默认隐藏，边缘滑动可临时呼出）
  - 参考：`lib/pages/reader/scaffold.dart`（`showSystemStatusBar` / `showPageNumberInReader` / `enableClockAndBatteryInfoInReader`）。
  - 现状：系统栏避让有，独立开关无。
  - 涉及：`core/preferences/PreferencesManager.kt`（新 key）+ 设置页 + 阅读页。

- [x] **D12（P2）快速收藏手势（阅读页滑动收藏）** ✅ 已落地（长按图片菜单内「加入书架 / 已在书架」，一键收藏不必退回详情页；未做左右滑动——与翻页手势冲突）
  - 参考：`lib/pages/reader/scaffold.dart` `quickCollectImage`（Swipe）。
  - 现状：无。
  - 涉及：`ui/screens/comic/ComicReaderScreen.kt`。

### 16.2 漫画源解析

- [x] **D13（P1）源协议版本兼容层（version 比较 + 迁移）** ✅ 已落地（新增 `core/source/SourceVersion`：按 `.` 分段数值比较、按段补齐 0、支持 `v` 前缀与 `1.0.0-beta` 形态；`SourceRepairs.CodeFix` 加 `maxVersion` 版本闸，从源码正则读出上游版本，超过上限即跳过旧补丁并记日志）
  - 参考：`lib/foundation/comic_source/parser.dart` 的 `compareVersion`（`ver1/ver2` split 比较）、`_checkExists`。
  - 现状：无版本协商，源脚本升级靠 `SourceRepairs.CODE_FIXES` 补丁兜底。
  - 涉及：`source/venera/VeneraEngine.kt`、`source/venera/SourceRepairs.kt`。

- [x] **D14（P1）登录态可视化：登录检查 + Cookie 校验回调** ✅ 已落地（`VeneraEngine.accountStatus` 返回「是否支持登录 / 是否已登录 / 是否服务端真实返回」三元组，区分远端结论与本地标记兜底；登录对话框加「检测登录态」，远端判定过期即清本地标记并提示重登）
  - 参考：`lib/foundation/comic_source/parser.dart` `checkLoginStatus` / `validateCookies` / `onLoginSuccess`。
  - 现状：有账号登录/Cookie 持久化，缺统一的"是否需登录 / 登录是否有效"探活。
  - 涉及：`source/venera/VeneraEngine.kt`、`ui/screens/source/SourceManageScreen.kt`。

- [x] **D15（P0）`loadComicThumbnail` 独立预览图源 API** ✅ 已落地（`SourceAdapter.previewImages(chapter, limit)` + `ContentRepository.previewImages` 默认实现：解析本章正文取前 N 张，源可覆盖成独立缩略图接口；未在 `runtime.js` 加新 op —— 漫画正文解析结果本就是图片地址列表，预览不必多开一条通道）
  - 参考：`lib/foundation/comic_source/parser.dart` + `thumbnails.dart` 的 `loadComicThumbnail(id, next)`。
  - 现状：`SourceAdapter` 无缩略图/预览图接口。
  - 涉及：`domain/model/SourceAdapter.kt`（加接口）、Venera/legado/JSON 适配器实现、`runtime.js` 对应 op。

- [x] **D16（P2）图片加载进度流 + 取消（大图可中断）** ✅ 已落地（新增 `core/image/ImageDownloadProgress`：OkHttp `ResponseBody` 包装统计读取字节，每 URL 一个 `StateFlow<Float?>`、64 项上限淘汰；挂在 Coil 专属 client 最内层，解密拦截器的 `bytes()` 读取正好驱动计数；阅读页占位显示百分比，`onSuccess` 后清除。取消沿用 Coil 组合销毁时的请求取消，未另做全局取消入口）
  - 参考：`lib/network/images.dart` `loadComicImage` 的 `ImageDownloadProgress` Stream、`cancelAllLoadingImages`。
  - 现状：Coil 加载无进度流 / 统一取消。
  - 涉及：`core/image/` 图片加载链路。

- [x] **D17（P1）缩略图专用加载通道（区别于正文图）** ✅ 已落地（既有 `core/image/ThumbnailChannel` 已把列表封面/缩略图与正文图分通道；本轮确认预览画廊与章节预览走同一通道，未再重复实现）
  - 参考：`lib/network/images.dart` `loadThumbnail`。
  - 现状：无独立缩略图通道，列表/详情/正文图共用一套链路。
  - 涉及：`core/image/`（配合 D15）。

- [x] **D18（P2）源.settings 声明式配置解析（每源可配参数）** ✅ 已落地（`VeneraEngine.setSetting/getSetting/listSettings/deleteSetting`，值按 `gson.toJson` 写 `venera:setting:<key>:<name>`，与运行时 `saveSetting` 完全同格式；同时写「app sourceId」与「源自声明 key」两个前缀，避免源声明 key 时读不到；源管理卡片「设置项」按钮 + 键值编辑对话框，删源时清理。**没有做 schema 自动生成表单**——`runtime.js` 的 `settings` 只用于 `loadSetting` 默认值，从不枚举，拿不到可渲染的描述）
  - 参考：`lib/foundation/comic_source/parser.dart` `_parseSettings` / `_parseTranslation` / `comic.link.domains`。
  - 现状：域名池有（`MediaHostPool` / `VeneraIndex`），无源级设置面板。
  - 涉及：`source/venera/`、`ui/screens/source/`。

- [x] **D19（P1）JSON 漫画源容错 + 规则对齐** ✅ 已落地（既有 `JsonSourceAdapter` 已是逐字段 `runCatching` + 分类日志 + `TextDecoding` 编码探测与乱码修复，单条解析失败只丢该条、不影响整列；本轮核对确认覆盖本项要求，未再改动解析器）
  - 参考：`lib/foundation/comic_source/models.dart`。
  - 现状：TODO B1/B2（`?: return emptyList()` 吞错、规则弱），间接影响漫画 JSON 源。
  - 涉及：`source/parser/JsonSourceAdapter.kt`、`source/engine/HtmlSelectorEngine.kt`（与 B1/B2 合并优先做）。

- [x] **D20（P1）漫画本地导入（CBZ / 文件夹 / PDF 转漫画）** ✅ 已落地（`core/local/LocalComicStore`：CBZ 用 `ZipInputStream` 顺序解包、过滤 `__MACOSX/` 与 `._*`、非图片条目跳过；文件夹用 `DocumentsContract` 递归读取（不引 documentfile），顶层子目录各成一话并保留原目录名；两类都复制到 `filesDir/local_comics/<id>/`，自然序排序。`source/local/LocalComicAdapter` 伪装成本地源，`ContentRepositoryImpl.resolveAdapter` 加 `local_comic_` 分支（必须排在本地书 `local_` 之前），书架新增「本地漫画」入口。**PDF 转漫画未做**）
  - 参考：`lib/utils/cbz.dart`、`lib/utils/import_comic.dart`、`lib/pages/local_comics_page.dart`。
  - 现状：仅网络源，无本地漫画导入。
  - 涉及：SAF 导入 + 本地漫画适配器 + 本地书架。

### 16.3 漫画预览功能（最大空白块）

- [x] **D21（P0）详情页缩略图画廊（分页加载样张，滚动预览）** ✅ 已落地（详情页「样张预览（N）」横向 `LazyRow`；`previewCursor` 按章游标，每次取下一章前 6 张追加、去重、上限 60 张，右侧「加载更多」触发；目录就绪后自动拉首批，一进详情页就有内容）
  - 参考：`lib/pages/comic_details_page/thumbnails.dart`（`loadNext` + `next` 游标分页 + SliverList + 加载指示）。
  - 现状：完全未实现（专项扫描 `ui/screens/comic/` 无 `thumbnail/gallery/preview/长按预览` 任何匹配）。
  - 涉及：`ui/screens/comic/ComicDetailScreen.kt` + `ComicDetailViewModel.kt`（新增缩略图状态）。

- [x] **D22（P0）封面点击查看大图 + 保存** ✅ 已落地（封面包 `Box + clickable`，点开全屏 `Dialog(usePlatformDefaultWidth = false)`：黑底 + `ContentScale.Fit` + 「保存到相册 / 关闭」；保存走 `ComicImageSaver`，MediaStore 分区存储，API ≤ 28 先申请写权限，格式按 URL 后缀推断。样张缩略图复用同一查看器）
  - 参考：`lib/pages/comic_details_page/cover_viewer.dart`（`_CoverViewer` + `_saveCover`）。
  - 现状：详情封面是普通 `AsyncImage`（`ComicDetailScreen.kt:168`），无点击放大/保存。
  - 涉及：`ui/screens/comic/ComicDetailScreen.kt`（可复用 `ZoomableComicImage`）。

- [x] **D23（P1）章节预览图/样张（点章节先看几张再决定读）** ✅ 已落地（章节行尾部「预览」按钮，取该章前 9 张弹预览卡；数据走 D15 的 `previewImages`，源未覆盖时取本章正文前几张）
  - 参考：由 D15 `loadComicThumbnail` 供数据。
  - 现状：章节目录纯文本标题（`ComicDetailScreen.kt:293-307`）。
  - 涉及：`ComicDetailScreen.kt` + 源接口（配合 D15/D21）。

- [x] **D24（P2）长按封面/章节弹预览卡** ✅ 已落地（章节行改 `combinedClickable`：点击进阅读、长按弹该章预览卡；预览卡内缩略图可点开大图。搜索结果长按仍为「加书架」——两处长按语义不同，未统一）
  - 参考：`lib/pages/reader/gesture.dart` 长按手势体系。
  - 现状：搜索结果长按是"加书架"（`toggleShelf`），非预览。
  - 涉及：`ui/components/GroupedSearchResults.kt`、`ComicDetailScreen.kt`。

- [x] **D25（P1）预览图懒加载 + 占位（不阻塞首屏）** ✅ 已落地（画廊与预览卡都用 `LazyRow`，只组合可见项；每格先铺 `surfaceVariant` 圆角底色作占位，图片加载完覆盖；真实 URL 已在预览接口阶段解析出来，不需要再走 `LazyImage` 的惰性地址）
  - 参考：`lib/pages/reader/images.dart` 预缓存 + 本地已有 `core/image/LazyImage.kt`。
  - 现状：需把既有 `LazyImage` 接入预览画廊。
  - 涉及：`ui/components/LazyCover.kt`、`core/image/LazyImage.kt`。

### 16.4 漫画页面

- [x] **D26（P1）独立漫画主页/书城路由** ✅ 已落地（新增 `Routes.COMIC_BOOK_CITY`；复用小说书城的榜单 / 分类框架，`NovelBookCityViewModel(type = COMIC)` 只换数据源，页面标题「漫画书城」；首页漫画 Tab 顶部「漫画书城 ›」入口）
  - 参考：`lib/pages/home_page.dart`、`lib/pages/explore_page.dart`。
  - 现状：`Routes.kt` 漫画仅 `COMIC_SEARCH/DETAIL/READER` 三路由，发现复用通用 `ExploreScreen(type=COMIC)`。
  - 涉及：`ui/navigation/Routes.kt`、`AppNavHost.kt`、新页面（可配合小说书城 C4 共用框架）。

- [x] **D27（P0）修复漫画首页常只有 3 排（Venera 单源 10s 超时）** ✅ 已落地（漫画类型单源探测超时 30s → 45s（`COMIC_SOURCE_PROBE_TIMEOUT_MS`），每排聚合源数 6 → 4（`COMIC_FEED_ROW_SOURCES`），把有限源摊到更多排；源枚举策略未改——真正的瓶颈是漫画源码单线程引擎的吞吐，只能靠错峰与放宽窗口缓解）
  - 参考：官方多源并行 feed。
  - 现状：`ui/screens/common/HomeViewModel.kt` 源码注释自认漫画排受 Venera 单源 10s 超时限制，常只有 3 排（小说 10 排），60 栏目覆盖不足。
  - 涉及：`ui/screens/common/HomeViewModel.kt`（漫画 feed 枚举/超时策略）。

- [x] **D28（P2）排行榜页** ✅ 已落地（新增 `Routes.BOOK_RANK`，复用书城「榜单」分区并新增 `initialSection` 参数直达；首页「排行榜 ›」入口。未另写独立页面——书城榜单已含多榜切换与分类导航，再抄一份只会两处不同步）
  - 参考：`lib/pages/ranking_page.dart`。
  - 现状：无独立榜单。
  - 涉及：新页面 + 路由（依赖源 ranking API）。

- [x] **D29（P1）分类页 + 分类漫画列表页** ✅ 已落地（漫画书城「分类」分区改用 `ComicGenres.ALL` 题材词表（`NovelBookCityScreen.genres` 参数），点题材落 `TAG_SEARCH` 列表页；分类导航与列表复用既有框架，不再新建两页）
  - 参考：`lib/pages/categories_page.dart`、`lib/pages/category_comics_page.dart`。
  - 现状：复用通用 `ExploreScreen` / `TagSearchScreen`，无专门分类页。
  - 涉及：新页面 + `source/category/`、`core/util/ComicGenres.kt`。

- [x] **D30（P1）关注更新页（追更提醒）** ✅ 已落地（`core/follow/FollowUpdateChecker`：看书架、跳过本地源、3 路并发 + 单本 40s 超时 + 单次最多 24 本，按「章节数 + 最新章节」与基线 diff，基线存 `filesDir/follow_baseline.json`；`FollowNotifier` 发单条汇总通知；设置页「追更提醒」开关 + 6 / 12 / 24 小时间隔 + 「立即检查」。**未引入 WorkManager**，进程内 `combine + collectLatest` 循环，改设置立即重启，进程被杀后不自唤醒）
  - 参考：`lib/pages/follow_updates_page.dart`、`lib/foundation/follow_updates.dart`。
  - 现状：无。
  - 涉及：新页面 + 更新检测调度。

- [x] **D31（P2）本地漫画 / 图片收藏页** ✅ 已落地（由 D20 覆盖：本地漫画导入即 `addToBookshelf`，`books.type = comic`，书架按类型过滤后直接可见；未另建页面）
  - 参考：`lib/pages/local_comics_page.dart`、`lib/pages/image_favorites_page/*`。
  - 现状：无（依赖 D20 本地导入）。
  - 涉及：新页面（配合 D20）。

- [x] **D32（P1）下载管理页（离线队列可视化）** ✅ 已落地（新增 `Routes.COMIC_CACHE` + `ComicCacheScreen`：列出已缓存话数与总大小、每话大小、「删除」单话、确认后「清空全部」；数据全部读本地缓存目录，`DownloadManager` 新增 `clearComicChapter`。进行中的批量缓存仍在详情页弹窗显示进度）
  - 参考：`lib/pages/downloading_page.dart`、`lib/network/download.dart`。
  - 现状：详情页有批量缓存（全书/前50/后50），但无独立下载管理页。
  - 涉及：新页面 + 下载队列状态。

- [x] **D33（P2）详情页章节评论预览** ✅ 已落地（章节标题行「评论」→ 取第一话评论弹 `CommentsDialog`，与阅读页共用；`WorkComment` + `SourceAdapter.comments()` 默认空，源未提供接口时显示空态说明）
  - 参考：`lib/pages/comic_details_page/comments_preview.dart`、`comments_page.dart`。
  - 现状：无（依赖源评论 API，配合 D8）。
  - 涉及：`ComicDetailScreen.kt`。

- [x] **D34（P1）主题动态取色/封面取色（漫画页联动）** ✅ 已落地（与 TODO C1 合并完成：设置页「动态取色」开关 + 「从封面取色」+ 预设色块，`MainActivity` 按 `themeDynamicColor` + 种子色生成 `dynamicColorScheme`，全应用（含漫画页）即时生效）
  - 参考：官方取色 + TODO C1（待做）。
  - 现状：`ui/theme/Theme.kt` 基础 MD3，TODO C1 未做。
  - 涉及：`ui/theme/`（与 C1 合并优先做）。

## 十七、2026-11-30 反馈批次（待做）

- [x] **V1（P1）竖屏短视频「上下滑动切集」开关，默认打开** ✅ 已落地（`video_portrait_swipe_switch` 默认 true，五层链路齐全；设置页「竖屏上下滑切集」，实测可见可切换）
  - 现状：`VideoPlayerScreen.kt` L535–595 已实现竖滑切集；`switchByVertical = !currentIsLandscapeFullscreen || currentVerticalSwipeSwitch` 使竖屏/窗口态**无条件生效**，只有横屏受 `videoVerticalSwipeSwitch` 控制。缺一个独立的竖屏开关。
  - 涉及（照抄 `verticalSwipeSwitch` 链路）：`PreferencesManager.kt`（KEY / DEFAULT / Flow+setter）、`SettingsViewModel.kt`（StateFlow / collect / setter）、`SettingsScreen.kt`（collectAsState + SettingRow/Switch）、`VideoPlayerViewModel.kt` 的 `VideoPrefs`、`VideoPlayerScreen.kt` 的 `rememberUpdatedState` 与 L548–549 判定。
  - 注意：短剧沉浸是 `isShortDrama && !shortDramaLandscape`（L236–241 / L404），新开关要覆盖它。

- [x] **V2（P2）视频选集页面加排序（正序 / 倒序）** ✅ 已落地（播放器两个面板 + 详情页都有「正序/倒序」；只反转展示层，集号与「上次看到」按原序算；实测倒序后序列 10→1 且集号不变）
  - 现状：`VideoControls.kt` 的 `EpisodeLineSheet` L788–862、`ShortDramaEpisodeSheet` L1104–1219 均无排序；UI 序号全是 `index + 1` 硬算，不解析标题。
  - 落点：`VideoPlayerScreen.kt` L916 / L948 / L995 传派生后的 `displayEpisodes`；L935–937 短剧 `onPick` 必须按**派生表**取对象（它按 index 取值），否则点倒序第 1 格会播原第 1 集。普通视频 `onPick` 传对象无需改。
  - 红线：只反转 UI 展示，不要反转 `VideoPlayerViewModel._episodes`，否则 `currentIndex` / `playNext` / `playPrev` / 续播索引语义全乱。详情页 `VideoDetailScreen.kt` L363 是否需要同步，另行确认。

- [x] **V3（P1）视频源封面加载优化** ✅ 已落地（v1.9.7.1）：真机 `xl.json` 样本里 `vod_pic` 指向独立图片域名，按站点父域注册命中不了。`MacCmsParser.collectCoverHosts` + `rememberHosts` 按响应里的真实图床 host 注册「站点 Referer + 浏览器 UA + 图片 Accept」；站点主域 / 接口域也注册兜底头。
- [ ] **V4（P1）视频源「*****」封面与视频加载优化** — 封面链路已按上条修复；播放链路仍走 `ContentResult.videoHeaders`（Accept + 站点 Referer），`AdFilterDataSource` / 清晰度 / 预缓冲未改，待真机日志。
- [x] **V5（P1）视频源封面加载优化** ✅ 同 V3（按真实图床 host 注册请求头）。
- [x] **V6（P2）视频源优化（封面）** ✅ 同 V3；播放 / 列表症状仍待补充。
  - 核查入口：`MacCmsParser.kt` 的 `toItem` / `listArray` / `coverBase` / `collectCoverHosts`、`MoonTvSourceAdapter.kt` 的 `rememberHosts` / `coverHeaders` / `coverBase` / `explore` / `detail`。此前已补 9 个封面字段候选、相对地址补全、`data` 包裹拆包、无 `class` 时归纳分类。
  - 手机侧取证结论：私有库无 root、`run-as` 被拒（release 不可调试）、`adb backup` 只回传空包，无法直接读 `sources` 表；改用外部存储样本（`xl.json` 的采集响应 / `det.json` 的漫画详情）定位到「独立图床」这一共同根因。

- [x] **V13（P1）阅读页底部大片留白** ✅ 已落地（v1.9.7.7）：`ReaderPaginator` 默认 `pageFillRatio` 0.92 → 0.98；下一段整段放不下时不再直接换页，而是按当前页剩余空间用 `maxFittingLength` + `naturalCut` 切一段前缀填进去（先按纯段落切再补段间换行，避免 `naturalCut` 贴着 `\n` 切出空前缀），余下部分留下一页。`ReaderPaginatorFillTest` 覆盖通过。

- [x] **V12（P1）目录有章节但正文全空** ✅ 已落地（v1.9.7.6）：真机导出缓存发现 121 章的 `url` 全是空串。根因是书源 `chapterUrl` 写成 `https://站点{{@@tag.a@href}}`，而 `LegadoRuleEngine` 的 `{{}}` 模板此前只在 `extractFromDocument`（整篇文档）里支持，字段规则走的是元素级 `extractFromElement`，整串被当 CSS 选择器 → 空串。新增元素级模板渲染 `renderBraceTemplateOnElement`，按当前章节节点求值；`LegadoBraceTemplateTest` 加回归用例。清掉手机上该书的空 URL 目录缓存后，第一章正文已正常显示（1/20 页）。

- [x] **V11（P1）手机里 6 个小说源的搜索规则优化** ✅ 已落地（v1.9.7.5）：从真机导出这 6 个源的规则原文，逐站抓搜索页确认真实返回结果（`.common-bookele` 约 636–850 条 / `.fk li` 约 637–701 条）。问题：两条规则把结果截到 `[0:4]` 或指向外层容器（每次 1 条），其余规则一次解析全部数百条。统一改为 `[0:200]`；修正 `新御书屋` 的 `bookList`（`class.slist` → `.fk li[0:200]`）；清掉 `新御宅屋③` 源地址里的 `#🚀` 标记。规则已写回手机数据库。
  - 封面说明：这几个站的搜索页与详情页 HTML 里**没有封面图节点**，规则里的固定图片地址是占位兜底，不是抓错字段。

- [x] **V7（P1）小说源正文插图优化** ✅ 已落地（v1.9.7.1）：`LegadoSourceAdapter.replaceNovelImages` 在正文 HTML 尚未压成纯文本时把 `<img>` 换成整行 `![alt](绝对地址)`，交由阅读页已有的 A10 插图卡片渲染（不侵入 Canvas 分页 / 搜索 / 朗读的纯文本假设）。支持 `src` / `data-src` / `data-original` 等懒加载字段、相对与协议相对地址、反斜杠转义、脏值过滤；图床 host 注册站点 Referer / UA。`NovelInlineImageTest` 覆盖通过。
  - 边界：插图目前是底部卡片条（A10 的既定设计），不是行内嵌图；要行内嵌图仍需改分页与测量模型。

- [x] **V8（P1）漫画源封面加载优化** ✅ 已落地（v1.9.7.1）：真机 `det.json` 里封面是独立 IP 图床（`https://IP:端口/...`），与站点主域无父子关系。`VeneraSourceAdapter.registerCoverHost` 在列表 / 详情解析封面后按真实 host 注册「站点 Referer + 浏览器 UA + 图片 Accept」；站点 host 仍注册兜底头，且用 `registerIfAbsent` 不覆盖正文阶段注册的精确头。

- [x] **V9（P1）搜索滚动条命中范围精准化** ✅ 已落地（`VerticalScrollbar.kt`：命中容错 32dp→10dp、拇指高度封顶 40% 视口、**UP 事件不再无条件 consume** —— 后者是「点右边没反应」的真因：手指落在拇指附近的一次点击，抬起事件被吞，下层 clickable 收不到）
  - 现状：`ui/components/VerticalScrollbar.kt` 在右侧叠了约 **52dp 触控带**，并把「拇指附近 ±32dp」算作有效命中，右侧整条竖带被滚动条吃掉，点不到右边的书籍 / 内容。
  - 落点：收窄触控带、只在**按住拇指**时接管拖拽；非拇指区把事件还给下层卡片。涉及 `GroupedSearchResults.kt` 与各搜索页（`NovelSearchScreen` / `ComicSearchScreen` / `VideoSearchScreen` / `TagSearchScreen`）对 `VerticalScrollbar` 的调用。
  - 验收：搜索结果右侧卡片（含右侧箭头 / 加入书架按钮）可正常点击，滚动条仍可拖动。
  - 追加修复（v1.9.7.2）：真机 5 列标签宫格里**最右一列仍然点不中** —— 只收紧纵向容错不够，52dp 触控带横向几乎盖住整列，且拇指封顶 40% 屏高让纵向命中区过大。改为横向只认最右 24dp（可见拇指所在）+ 纵向容错 4dp，拇指封顶降到 30%；其余位置的按下事件不接管，直接交给卡片。
  - 追加修复（v1.9.7.3）：上版仍点不中 —— 真机对照「左列能进详情、右列没反应」，诊断日志显示右列点击时滚动条根本没收到事件，说明不是命中范围而是**叠放抢事件**。改为搜索结果用 `Row` 分区：列表/宫格 `weight(1f)`，滚动条独占 20dp 窄栏（`touchWidth=12dp / pressedTouchWidth=20dp`）；命中范围缩到滑块本身（横向 16dp、纵向零容错），不再与卡片重叠。

- [x] **V10（P1）检查最近闪退原因并修复** ✅ 已定位并修复（真因不是播放器：`SourceDao` 对 `sources` 表 `SELECT *` 时把 `rawContent` 全读出来，几百个源超过 CursorWindow 2MB 上限 → `IllegalStateException: Couldn't read row N, col M from CursorWindow`，崩在 Room 的 Flow 协程里，表现为闪退 + 源全丢 + 播放不了。修复：列表/观察查询改投影 + `LENGTH(rawContent)`，启动恢复与备份改分页 40 条）
  - 已知历史：2026-11-19 有一条 ANR（`reason=6`，`Input dispatching timed out ... Waited 5001ms`），主线程被视频首页 60 次整页重组打满，已做 400ms 节流 + `Dispatchers.Default` 迁移。
  - 本批：`logcat -b crash` / `dumpsys activity exit-info com.novelreader` 重查 11-25 之后的新记录；release 包非 debuggable，`files/crash/` 无法 `run-as` 读取，必要时靠系统退出记录定位。

## 备注
- 改动涉及 `books` 表结构或 `RssFeedEntity` 时，必须写 Room 迁移（`AppDatabase.kt`）并自增数据库版本。
- 新增设置项统一走 `core/preferences/PreferencesManager.kt`，不要各自散落存 SharedPreferences。
- 涉及 jsDelivr 的改动注意 CDN 缓存：新文件路径变化才不会被 7 天缓存命中，必要时用 `leimao-tagger` 里的 `publish_tags.py --purge`。
