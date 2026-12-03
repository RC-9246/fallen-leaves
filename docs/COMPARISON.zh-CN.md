# 内存工具对照与实测

以下对照保留了 1.7.0 的实测条件，并在 1.8.0 补充了文件区间、进程和游戏图层的测量。比较口径是一个动作处理了哪些资源、谁有权执行、执行后能测到什么。同一个「清理」按钮，可能意味着逐出干净文件页、结束进程、删除磁盘文件，或仅显示读数。

## 1.8.0 的扩展

- 文件选区可按最多八段预览驻留分布。具备所需权限与接口时还可读取脏页和回写页。与 util-linux 的 fincore 一样，读数取决于内核和文件权限。页是否驻留只表示采样当时的状态。[fincore 源码](https://github.com/util-linux/util-linux/blob/master/misc-utils/fincore.c)
- 游戏可以使用独立的 SurfaceFlinger 图层测量，与已有的 HWUI 界面帧测量分开。结果给出采样数量和实际呈现间隔。小样本不能支持稳定的高分位估计。[Android 游戏帧率说明](https://developer.android.com/games/optimize/framerate) · [DroidPerf 项目](https://github.com/fortifying/DroidPerf)
- 系统支持时，可为缓存应用的独占内存组设置只针对匿名页的回收预算。这项按组控制的操作与旧版本的逐进程映射回收各有开关。[Linux cgroup v2](https://docs.kernel.org/admin-guide/cgroup-v2.html)


| 类别与代表 | 执行条件和实际结果 | 落叶覆盖到哪里 |
| --- | --- | --- |
| Windows 内存管理 · Mem Reduct、RAMMap | Mem Reduct 通过 Windows 系统调用修剪工作集、处理待机页列表等。RAMMap 可按优先级、物理页和文件查看内存分布，并保存快照。 | Android 的按钮对应本机实际存在的回收接口。原版的 Windows 待机列表分级和物理页视图只在原平台有相同含义。[Mem Reduct 源码](https://github.com/henrypp/memreduct/blob/2f5c55d15f69a2c88859e036b16c6f4c971e1968/src/main.c) · [RAMMap](https://learn.microsoft.com/en-us/sysinternals/downloads/rammap) |
| Unix 文件页 · vmtouch | 对可访问文件查询驻留、建议逐出，也能主动预读或锁页。逐出可减少 RAM 占用，再读文件可重新载入；锁页反而会占用 RAM。 | 落叶可通过系统选择器处理整份文件或指定区间，Root 用户也可选择 Download 的真实后端文件。在支持可信计数的文件系统上分别报告前后驻留。文件提供方、共享存储和内核会影响实际结果。没有常驻锁页功能。[vmtouch 手册](https://github.com/hoytech/vmtouch/blob/master/vmtouch.pod) |
| 内核和系统回收 · Linux、Android lmkd 与 mmd | Linux 能按接口回收干净页或可回收内核对象。lmkd 在内存压力下选择可终止进程；Android 17 起支持的 mmd 能与系统框架配合维护 zRAM、写回冷页、在应用回来时预取。设备须具备相应配置。 | 落叶按设备探测接口，在 Root 授权下提供限范围的文件页、匿名页、zRAM 和内核池操作。应用切换时机和逐进程预取由系统协调。逻辑换出量、zRAM 物理占用、目标进程驻留各有单独口径。[Linux 页缓存](https://docs.kernel.org/admin-guide/sysctl/vm.html#drop-caches) · [lmkd](https://source.android.com/docs/core/perf/lmkd) · [mmd](https://source.android.com/docs/core/perf/mmd) |
| 后台应用管理 · Hail、Shizuku | Hail 可通过不同授权模式停止、停用、隐藏或挂起应用。停止进程可能腾出内存并造成冷启动；包状态、通知和后台任务也可能改变。Shizuku 提供由 ADB 或 Root 身份执行受支持操作的通道。 | 落叶提供受条件限制的后台终止、可撤销的挂起等操作。可选的 Shizuku 通道限 ADB shell 身份。两个手动开关分别读取选中用户应用的 Android 内存报告，或在确认后请求系统终止其可回收的后台进程。自动监控沿用自身模式。[Hail 权限矩阵](https://github.com/aistra0528/Hail#working-mode) · [Shizuku 使用指南](https://shizuku.rikka.app/guide/setup/) |
| 存储清理 · SD Maid SE | AppCleaner 可以通过无障碍服务操作各应用的系统「清除缓存」按钮，有 ADB 或 Root 时也可调用系统接口。主要效果是腾出磁盘空间，自动操作需要适配系统设置界面。 | 落叶提供所选目录预览、清理前复核和应用缓存大小对照，私有磁盘缓存可由用户在系统设置中清理。磁盘释放量计入存储结果。[SD Maid SE 权限与工作方式](https://sdmse.darken.eu/setup) |
| 性能与泄漏诊断 · Perfetto、LeakCanary | Perfetto 可记录系统与进程内存时间线。LeakCanary 在已接入的应用内监视保留对象并分析堆快照，从引用链定位泄漏。采样和分析本身不修复泄漏。 | 落叶提供前台整机趋势、按需读取自身进程的驻留内存、PSS、Java 垃圾回收次数和耗时，以及设备公开的换页与重新调入计数。可将最近两分钟的前台样本分阶段导出 CSV，也可另行开启七天低频记录。完整系统轨迹与堆引用链仍由专业工具提供。[Perfetto 内存分析](https://perfetto.dev/docs/case-studies/memory) · [LeakCanary](https://square.github.io/leakcanary/fundamentals-how-leakcanary-works/) |
| 应用内部缓存 · Glide 等资源所有者 | 应用可让自身的 Glide 实例归还图片内存缓存和可复用资源。正在展示的对象和磁盘图片另有生命周期。后续重新解码可能增加延迟。 | 落叶可回收自身 Java、SQLite 和原生分配器资源。合作应用可实现图片缓存等动作并回报结果；只有持有这些对象的应用知道何时可以释放。[Glide 缓存](https://bumptech.github.io/glide/doc/caching.html#resource-management) · [落叶协作协议](COOPERATION.md) |

## 其他开源、桌面及厂商工具

| 工具或机制 | 能力与落叶的差异 |
| --- | --- |
| memhogs-android | 项目通过 Shizuku 查看进程并请求系统结束后台应用。落叶同样可按应用执行和取消，并显示能辨识的主进程、私有进程和系统提供的 PSS 或 RSS。结束前的进程大小包含共享页，无法据此核算实际腾出的物理内存。[memhogs-android 发行说明](https://github.com/cicerothoma/memhogs-android/releases) |
| nocache | 可以记录操作开始时已经驻留的文件页，在操作结束时尽量保留原来的热页。落叶能查询并请求逐出选定文件的驻留页。要对其他应用此前的复制或下载区分原有热页，需要在那次操作开始时就观察文件。[nocache 的实现说明](https://github.com/Feh/nocache) |
| earlyoom、DAMON_RECLAIM | earlyoom 在压力下选择进程并发送终止信号。Linux DAMON_RECLAIM 在具有相应模块与访问监测的内核上主动寻找冷页。落叶分别提供阈值与定时监控、手选目标以及设备能力探测。普通应用无法向内核补装这些能力。[earlyoom](https://github.com/rfjakob/earlyoom) · [内核 DAMON_RECLAIM 文档](https://docs.kernel.org/admin-guide/mm/damon/reclaim.html) |
| WinMemoryCleaner、System Informer | Windows 工具能请求修改页写回、工作集调整，部分操作还依赖专用驱动。Android 的回收对象包括可重读文件页、匿名页以及设备实际提供的 zRAM 与内核池。写回量、换出量和空闲物理页应当分别核算。[WinMemoryCleaner 实现](https://github.com/IgorMundstein/WinMemoryCleaner/blob/a19f25719c9b9a58a0acea99cb8adb4737d2d318/src/Service/ComputerService.cs) · [System Informer 实现](https://github.com/winsiderss/systeminformer/blob/b365d1a89e104abe014ff2d853e8b91807d0defd/SystemInformer/memlists.c) |
| Samsung Galaxy Device Care | 三星公开说明「清理内存」会停止后台应用，用户可设置排除名单。落叶允许按目标请求退出，并区分仅提醒、回收自身及 Root 回收；不同设备能否保住通知和后台任务取决于应用及系统策略。[三星 Device Care](https://www.samsung.com/us/support/answer/ANS10001953/) |
| Chrome Memory Saver | 浏览器会让闲置页签进入非活动状态，用户回到页签时再载入。浏览器拥有页签状态与豁免条件。落叶可向已接入协作协议的资源所有者提出请求，实际卸载和恢复由浏览器实现。[Chrome 性能设置](https://support.google.com/chrome/answer/12929150) · [落叶协作动作](COOPERATION.md) |
| systemd-oomd、Android lmkd | systemd-oomd 用 PSI 与 cgroup v2 对配置允许的进程组采取行动。lmkd 根据 Android 的进程重要性和压力选取目标。落叶读取整机内存 PSI，按连续三次达标触发用户选好的动作。选择仅提醒即可采集压力事件；系统的杀进程策略仍由相应守护进程负责。[systemd-oomd](https://www.freedesktop.org/software/systemd/man/latest/systemd-oomd.service.html) · [Android lmkd](https://source.android.com/docs/core/perf/lmkd) · [Linux PSI](https://docs.kernel.org/accounting/psi.html) |
| Linux Multi-Gen LRU | 内核按最近访问代际组织可回收页，访问老化及回收由系统维护。落叶在 Root 模式下探测设备实际公布的接口。旧内核缺少相应实现时，应用内的开关无法提供代际回收。[内核 Multi-Gen LRU 文档](https://docs.kernel.org/admin-guide/mm/multigen_lru.html) |
| util-linux fadvise、vmtouch 区间模式 | 两者可向内核指定文件偏移及长度。落叶也可仅选一个文件的某个区间，输入起点和长度后将范围向内对齐到完整页。文件描述符能观测驻留时，可验证选区的实测页数，忙页、脏页或共享存储会影响结果。[util-linux fadvise 源码](https://github.com/util-linux/util-linux/blob/master/misc-utils/fadvise.c) · [vmtouch 的区间参数](https://github.com/hoytech/vmtouch/blob/master/vmtouch.pod) · [Linux posix_fadvise](https://man7.org/linux/man-pages/man2/posix_fadvise.2.html) |

落叶与上游 vmtouch 在同一台 8T 上做了五轮实测。两者都能将指定 4 MiB 文件的 1024 个干净驻留页降到 0。这是 1.6.0 的整文件对照。1.7.0 另外验证了局部回收：同一 SHA 的正式包在 Android 7（4 KiB 页）和 Android 17（16 KiB 页）各做五轮，4 MiB 文件中选定的 1 MiB 每轮降至 0 个驻留页，区间外的 3 MiB 均保持驻留，文件内容一致。这两组实验分别说明整文件的回收量和局部回收的边界。[1.6.0 配对条件](VALIDATION-1.6.0.md) · [1.7.0 分区间实测](VALIDATION-1.7.0.md)

## 怎样比较一次操作

在相同工作负载下记录起点、清理后和切回应用后的读数。对文件页看驻留变化和重读成本；对匿名页同时看进程驻留、逻辑交换和整机 zRAM 物理占用。对 GC 看运行时估算的对象回收量、阻塞式 GC 耗时及进程驻留。分配器可能保留已空出的堆页供后续复用。同一时间其他应用也可能在用内存；整机计数本身不能将变化归因到一个按钮。[Android 内存指标](https://developer.android.com/topic/performance/memory/metrics) · [ART 运行时计数](https://developer.android.com/reference/android/os/Debug#getRuntimeStat(java.lang.String))

运存图下打开「记录最近两分钟的前台运存」后，每秒最多保留一个已有的屏幕采样，窗口最多 121 行。可先点「标记新阶段」，做一次清理，再选择「导出 CSV」。离开运存页、锁屏或采样间隔超过三秒都会形成分段。停止记录后可以导出最后一个窗口，再次开启会开始新记录。导出使用系统「创建文档」选择器，后台监控不会因此额外采样。

CSV 的 `elapsed_realtime_ms` 是开机以来的经过时间（含睡眠），`interval_since_previous_ms` 是与上一个样本的间隔。`segment` 标明段号；`segment_start` 中的 `start`、`mark`、`resume`、`gap` 分别表示开始、手动标记、恢复前台和采样中断。内存列按字节记录，交换空间列采用逻辑大小，PSI 列是十秒平均的等待时间百分比。未提供的读数保留空单元格，实际测得的零保留为零。

## 区分压力、长期趋势和进程退出

- **内核压力。** PSI 的 `some avg10` 表示至少有一部分任务因内存而等待的十秒平均时间占比。落叶读到这个字段时，才提供可新启用的压力条件。回收仍受所选模式的授权和限制。压力与占用阈值共用冷却，时间间隔独立。[内核对 some、full 的定义](https://docs.kernel.org/accounting/psi.html)
- **日常趋势。** 启用七天记录后，利用已启动的监控服务，每 15 分钟最多保存一次。按天显示的是样本里的可用运存最低值与最高值，瞬态峰值可能落在样本之间。需要定位哪条调用、哪个线程在何时申请内存时，可以改用 Perfetto 的事件轨迹。[Perfetto 内存事件及计数器](https://perfetto.dev/docs/data-sources/memory-counters)
- **后台监控为什么消失。** Android 11 起，可在落叶的系统退出记录旁看到最后成功写入的模式及其时间，最多查看 15 条自身记录。系统明确报告低内存终止才计为该原因；采样时的 PSS、RSS 和监控标记各有自己的时间点。其他包的退出记录、系统未保存的事件以及具体泄漏对象均在此功能范围之外。[Android 进程退出信息](https://developer.android.com/reference/android/app/ApplicationExitInfo) · [Android 进程状态标记](https://developer.android.com/reference/android/app/ActivityManager#setProcessStateSummary(byte%5B%5D))

## 还有哪些扩展有价值

- **跨设备、逐进程的长期采集。** 1.7.0 已提供整机七天低频趋势。要定位其他应用的逐进程分配轨迹，需要额外权限、合适的采样频率及对应进程的数据。Perfetto 可按设备与采集权限进一步分析。[Perfetto 内存计数器](https://perfetto.dev/docs/data-sources/memory-counters)
- **更多资源所有者接入。** 具体应用可以为自己的图片池、数据库或渲染资源实现已定义的协作动作。扩展效果取决于真实应用的接入及其回执，新增同名按钮不会自动获得访问权。[协作范围与回执格式](COOPERATION.md)

当前版本优先保留可单独启停、能确认权限和对象、可以观测结果的动作。进一步增加后台权限、长期遥测或厂商专有控制时，适合用对应设备和工作负载重新评估。
