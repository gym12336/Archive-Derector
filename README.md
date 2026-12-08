# Archive-Detector（提交包体检器）

Archive-Detector 是一个 Windows 桌面工具，供准备提交课程项目的同学在提交前检查作业 ZIP。它能发现目录多套一层、必交文件缺失、文件名写错、带了工具目录、泄露密钥、跨平台解压冲突等问题。可修复的问题会先给出预览，用户确认后另存为新 ZIP，再自动复查。整个过程在本机完成，原 ZIP 不会被修改。

核心程序只负责基础检查，其余检查以独立的插件 JAR 提供。放入或移出插件不需要修改核心代码。

## 功能一览

| 功能 | 由谁提供 | 显示在哪个入口 |
| --- | --- | --- |
| ZIP 读取：完整读取并校验每个条目 | 核心 | 工作台 |
| 目录层级：判断外层目录是否正确 | 核心 | 工作台 |
| 提交材料：按材料清单核对缺件、错名、内容不一致和多余文件 | 核心 | 工作台 |
| 修复导出：预览、确认、另存新 ZIP、自动复查 | 核心 | 工作台 |
| 提交材料检查：按课程固定结构核对必交文件 | 核心 | 经典界面 |
| 敏感信息检查 `secret` | 插件 | 工作台、经典界面 |
| 跨平台解压兼容 `portability` | 插件 | 工作台、经典界面 |
| README 链接检查 `readme` | 插件 | 经典界面 |
| 发行文件核对 `release` | 插件 | 经典界面 |

## 下载与运行

1. 获取 Windows x64 发行包 `ZipChecker-<版本>-windows-x64.zip`，可以从源码自行构建（见[开发](#开发)）。在资源管理器中对它使用「全部解压」，保持目录结构完整。
2. 在解压目录中以普通权限双击 `ZipChecker.exe`。发行包自带 Java 运行环境，不需要另外安装 Java。

发行包目录结构如下：

```text
ZipChecker/
├─ ZipChecker.exe        启动程序
├─ app/
│  ├─ zip-checker.jar    核心程序
│  └─ plugins/           插件目录，放入或移出 JAR 后重启即可启用或停用
├─ examples/             演示样例
├─ runtime/              随附的 Java 运行环境
├─ README.md
└─ LICENSE
```

如果从压缩软件中直接打开程序，程序可能继承压缩软件的管理员权限，Windows 会因此阻止普通资源管理器向窗口拖放文件。请先全部解压，再以普通权限启动；或者在窗口中点击「选择 ZIP」。

## 工作台：按材料清单检查

双击 `ZipChecker.exe` 后，屏幕右下角会出现悬浮窗。

1. 点击悬浮窗展开工作台，或者直接把 ZIP 从资源管理器拖到悬浮窗上。悬浮窗可以拖动位置。
2. 点击「选择 ZIP」选择待检查的包。
3. 选择材料清单来源：
   - **包内**：程序会自动查找 ZIP 中名为 `材料清单`、`提交清单`、`manifest`、`checklist` 等的 TXT、MD 或 CSV 文件。包内有多份清单时，点「从包内选择」指定其中一份。
   - **单独文件**：选择电脑上的清单文件。
   - **粘贴文字**：直接粘贴清单内容。
4. 点击「开始检查」。

### 三项基础检查

| 检查项 | 内容 |
| --- | --- |
| ZIP 读取 | 文件名先按 UTF-8 读取，失败后按 GB18030 读取。逐个读取全部条目，核对 CRC32 和大小。路径重复、路径中含 `..` 或绝对路径、同一名称既是文件又是目录时，检查会直接停止并提示重新打包。 |
| 目录层级 | 找出清单材料实际所在的外层目录，并与清单中的「根目录」比较。目录多套一层或少一层时，给出整体移动的修复。有多个候选目录时，程序不做猜测，会提示在清单中写明根目录。 |
| 提交材料 | 按清单逐项核对：<br>• 缺件时提示补交，可以选择本地的原文件或目录；<br>• 文件名或大小写写错时给出改名修复，依据是清单中的 SHA-256 唯一匹配，或者包内只有一个路径与清单仅大小写不同；<br>• 文件在规定位置但 SHA-256 不一致时，如果包内有唯一一个摘要一致的原件，可以确认替换；<br>• 清单中没有列出的文件、`.idea`、`.vscode`、`__pycache__`、`__MACOSX` 等工具目录，会提示确认是否移除。 |

启用了 `secret` 和 `portability` 插件时，报告中会多出这两项，每项一行状态。未通过的插件问题会列为待确认的问题。

### 修复与复查

- 选中一条问题，点击「预览修复」或「选择补充文件」。程序先显示将要改动的包内路径，用户确认后再选择新 ZIP 的保存位置。
- 每次修复都另存为新的 ZIP。保存前，程序会核对原包在检查后没有变化，再检查新路径是否重名、是否使用了 Windows 不允许的名称。新包写完后会被重新打开核对。
- 保存完成后，程序自动对新 ZIP 重新检查。原 ZIP 的内容保持不变，随时可以重新打开。
- 插件给出的自动修复（例如大小写冲突时改名）可以通过「一键修复（N）」一次应用全部。材料核对产生的修复仍需逐项确认，避免误删未列入清单但还要保留的文件。
- 改名或移动后的 ZIP 条目可能丢失 Unix 权限和符号链接标记。修复涉及这类文件时，请在目标系统上解压核对。

### 材料清单格式

每行写一条路径，从提交目录内部写起，包含实际的目录名、文件名和扩展名。清单文件使用 UTF-8 编码，可以保存为 TXT、Markdown 或 CSV。

```text
根目录: 03_项目名
project/README.md
project/LICENSE
project/docs/DESIGN.docx | 3f2a…（64 位十六进制 SHA-256，可选）
可选: project/examples/
```

- `根目录:` 指定外层目录，最多写一次。
- 以 `/` 结尾的路径表示一个目录及其内容。
- `路径 | 摘要` 为文件附上原件的 SHA-256。有摘要时，即使文件被改了名，程序也能在包内找到同一份文件。
- `可选:` 开头的条目不要求必交，但列入清单后不会再被提示为“未列入清单”。
- 也可以写成 `必交: project/README.md、project/docs/DESIGN.docx`。支持 `- `、`1.`、`[ ]` 这类列表前缀，以及带「路径」表头的 Markdown 表格或 CSV。
- 清单中至少要有一项必交材料。清单格式有误时，报告会指出出错的行号。

只写了「设计文档」这类名称、没有写路径的材料，程序无法核对，请补上路径后再检查。

## 经典检查界面

经典界面用于按课程规定的固定结构检查 ZIP，并显示全部插件的结果。启动方式如下：

```powershell
.\ZipChecker.exe --classic
.\ZipChecker.exe --classic .\examples\example-issues.zip
```

带上 ZIP 路径时会直接开始检查。不带路径时，在窗口中点击「选择 ZIP」。

核心自带的「提交材料检查」要求 ZIP 中只有一个外层项目目录，并包含以下文件：

```text
<外层目录>/project/README.md
<外层目录>/project/LICENSE
<外层目录>/project/docs/DESIGN.docx
<外层目录>/project/.git/HEAD
<外层目录>/release/RELEASE.md
<外层目录>/release/<至少一个发行文件>
```

缺少外层目录、必交文件或发行文件时结果为「有问题」；只有外层目录之外的多余文件或工具目录时结果为「待处理」。

窗口中的其他操作：

- 「复查当前 ZIP」：重新检查当前文件。同一个 ZIP 复查后，报告会标出哪些项目已经转为通过。
- 「复制检查结果」：把报告文字复制到剪贴板。
- 「选择核对文件」：检查结果中有发行文件时出现，可以用电脑上已经验收的文件核对包内的发行文件。
- 「检查项目」：查看当前启用的检查，并可以打开插件文件夹。

## 检查插件

发行包的 `app/plugins/` 自带四个插件。每个插件是一个独立的 JAR，只依赖 `src/api` 中的公开接口。

### 敏感信息检查 `secret`

扫描包内的文本文件（按扩展名和常见文件名判断，单个文件不超过 2 MB），查找以下内容：

- 私钥、AWS、GitHub、OpenAI、Slack、Stripe、Google 的密钥或令牌格式，以及 JWT；
- `password=`、`token:`、`api_key=` 这类赋值中的硬编码值；
- 数据库连接串中的口令；
- 身份证号和手机号；
- `.pem`、`.p12`、`.pfx`、`.jks`、`.key`、`id_rsa` 等密钥或证书文件。

`changeme`、`${DB_PASSWORD}`、`your_token` 这类占位值不会被报出。报告只给出文件和行号，不显示命中的明文。

### 跨平台解压兼容 `portability`

只读取文件名，检查同一份 ZIP 在 Windows、macOS 和 Linux 上解压时可能出现的问题：

- 仅大小写不同的路径、Unicode 归一化后重名的路径、同名的文件与目录；
- Windows 保留设备名（如 `CON`、`AUX`、`COM1`）和非法字符，以及路径段结尾的点或空格；
- 过长的路径、过深的层级、零宽字符和方向控制字符；
- `__MACOSX`、`.DS_Store`、`._*` 等 macOS 元数据；
- 文件名不是 UTF-8 编码。旧版 Windows 压缩工具常用 GBK，这样的包在 Windows 上通常正常，在 macOS 上会整包显示乱码。

出现严重冲突时结果为「有问题」，只有提示性的命名问题时为「警告」。结果按包内路径排序，每类问题最多列出 100 条。路径长度和层级按去掉外层项目目录后的路径计算。对于有把握的问题，插件会附带改名或移除的修复，工作台可以一键应用。

### README 链接检查 `readme`

读取 `project/README.md`，检查同一行内的普通 Markdown 相对链接是否指向包内实际存在的文件或目录，结果定位到行号。链接按包内路径精确匹配；只有大小写不同且候选唯一时，报告会给出正确的文件名。代码块、图片地址、外部网址、纯锚点链接不检查；引用式链接和 HTML 链接也不在检查范围内。

### 发行文件核对 `release`

读取 `release/RELEASE.md` 中的 `artifact=`（或「发行文件:」）和 `sha256=` 字段，计算包内对应发行文件的 SHA-256 并比对。也可以在经典界面点击「选择核对文件」，用电脑上已经验收的文件进行核对。

### 启用与停用

- **启用**：把插件 JAR 放进 `app/plugins/`，然后重启程序。
- **停用**：把 JAR 从这个目录移出，然后重启程序。
- 插件运行出错时，只有这一项显示为「未完成」并给出原因，其他检查结果不受影响。

## 演示样例

| 样例 | 用途 |
| --- | --- |
| `examples/manifest-example.zip` | 工作台演示：包内清单、文件改名、补交 `project/LICENSE`（可以选择发行目录中的 `LICENSE`）、移除 `.idea` |
| `examples/manifest-example-fixed.zip` | 上一个样例修复后的结果 |
| `examples/example-issues.zip` | 经典界面演示：README 第 4 行链接大小写错误、发行文件摘要与发布记录不一致 |
| `examples/example-fixed.zip` | 上一个样例的修复对照，全部检查通过 |

这四个样例由测试代码生成，并在打包时复制到发行包中。源码仓库中另有 [03_体检器演示.zip](examples/03_体检器演示.zip)，可以复现目录多套一层、文件错名、缺件和多余文件。所有样例都是演示材料。

## 开发

### 环境

- Windows
- JDK 17（构建脚本优先使用 `JAVA_HOME`，否则使用 `PATH` 中的 `javac`、`jar`、`java`、`jpackage`）
- PowerShell

项目不依赖第三方库，也不使用 Maven 或 Gradle，构建只用 JDK 自带的工具。

### 常用命令

在源码根目录执行：

```powershell
# 编译并运行全部测试
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target Test

# 从源码直接启动工作台，可以用 -Zip 传入待检查的包
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target Run

# 从源码启动经典界面并直接检查
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target Run -Classic -Zip .\examples\03_体检器演示.zip

# 运行测试后打包，在上一级目录的 release/ 生成 Windows 发行 ZIP 并输出 SHA-256
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target Package -Version 0.2.3

# 单独构建某个插件，产物位于 .build/plugins/
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target ReadmePlugin
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target ReleasePlugin
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target SecretPlugin
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target PortabilityPlugin
```

编译时开启全部静态检查警告（`-Xlint:all`）。临时编译目录位于 `.build/`，构建结束后会自动清理。

### 代码结构

```text
src/
├─ api/        公开接口：CheckRule、ArchiveView、Options、RuleResult、Finding
├─ core/       ZIP 读取、材料清单解析、目录层级、材料核对、修复导出、插件加载
├─ desktop/    两个入口：工作台 SubmissionWorkbench、经典界面 SubmissionWindow
└─ plugins/    readme、release、secret、portability 四个插件
test/          测试（带 main 方法的 Java 类）
test-plugin/   测试用的故障插件 FaultRule，用来验证插件出错时的隔离
scripts/       构建脚本 build.ps1
docs/          课程资料
```

一次工作台检查的主要调用顺序：

```text
Main.main
 └ SubmissionWorkbench.openArchive → checkArchive → inspect → run（SwingWorker 后台执行）
    └ SubmissionInspector.inspect
       ├ SubmissionZip.open / verifyContents      ZIP 读取
       ├ SubmissionManifest.parse                 解析清单
       ├ SubmissionLayout.resolve                 目录层级
       ├ checkMaterials                           提交材料
       └ InspectionEngine.runPlugins              插件
 └ SubmissionResults.show                         显示报告
修复：SubmissionRepair.export → SubmissionWorkbench.finished → 对新 ZIP 再次 inspect
```

## 编写插件

### 接口约定

插件实现 `cn.zipchecker.api.CheckRule`：

```java
public interface CheckRule {
    String id();       // 唯一编号，不能与其他检查重复，也不能使用核心的 structure
    String title();    // 显示在报告中的名称
    RuleResult check(ArchiveView archive, Options options) throws IOException;
}
```

- **输入** `ArchiveView`：ZIP 的只读视图。
  - `files()` 返回区分大小写、以 `/` 分隔的文件路径。如果 ZIP 中有唯一的外层项目目录，路径已经去掉这一层，例如 `project/README.md`。
  - `open(path)` 打开包内文件的输入流，由调用方负责关闭。
  - `readText(path)` 按 UTF-8 读取不超过 2 MB 的文本，并去掉 BOM。
  - `legacyNameEncoding()` 表示文件名是否不是 UTF-8 编码。
  - 视图只在本次 `check()` 调用期间有效。
- **输入** `Options`：可选参数。`artifactEntry` 是用户选择的包内发行文件，`referenceFile` 是电脑上的参考文件；未选择时分别为空字符串和 `null`。
- **输出** `RuleResult(id, title, status, findings)`：
  - `id` 必须与插件的 `id()` 一致；
  - `status` 取值为 `PASS`（通过）、`WARNING`（待处理）、`ISSUE`（有问题）或 `INCOMPLETE`（未完成）。
- **每条问题** `Finding(message, path, line, detail, suggestion[, fix])`：
  - `line` 为 0 表示只定位到文件；
  - `fix` 可选，取值为 `RENAME`（需要目标路径）或 `REMOVE`。提供 `fix` 的问题可以在工作台一键修复；没有把握时请保持为 `null`。

### 登记与打包

1. 在 `src/plugins/<名称>/` 下编写实现类。
2. 新建 `src/plugins/<名称>/META-INF/services/cn.zipchecker.api.CheckRule`，文件内容为实现类的全限定名，例如：
   ```text
   cn.zipchecker.plugins.readme.ReadmeRule
   ```
3. 在 `scripts/build.ps1` 中参照已有插件添加构建目标。`Build-Plugin` 编译插件时类路径中只有 `src/api`，插件如果使用了核心内部的类，编译就会失败。
4. 把生成的 `<名称>-check.jar` 放进 `app/plugins/`，然后重启程序。

### 核心如何加载插件

`InspectionEngine` 每次检查时：

1. 按文件名排序扫描插件目录中的全部 `.jar`；
2. 为每个 JAR 创建单独的 `URLClassLoader`，父加载器只提供公开接口；
3. 通过 `ServiceLoader` 读取登记信息，只接受由这个 JAR 自身提供的实现；
4. 依次调用各插件的 `check()`。

以下情况都会让这一项显示为「未完成」，其他检查照常进行：

- JAR 中没有登记实现；
- 编号为空或与其他检查重复；
- 返回的结果为 `null` 或 `id` 与声明不一致；
- 加载或运行时抛出异常。

插件目录的位置由 `Main.pluginDirectory()` 决定：

- 设置了系统属性 `zipchecker.plugins` 时，使用该目录；
- 否则使用主程序 JAR 旁边的 `plugins/`，在发行包中就是 `app/plugins/`。

工作台目前只显示 `WORKBENCH_PLUGIN_IDS`（位于 `SubmissionInspector.java`）中列出的插件，即 `secret` 和 `portability`。新插件如果要在工作台显示，需要把它的编号加进这个集合；经典界面会显示全部插件。

## 测试与持续集成

`build.ps1 -Target Test` 依次运行以下测试，任何一项失败都会让构建失败：

| 测试 | 覆盖内容 |
| --- | --- |
| `FindingTest` | `Finding` 和 `Fix` 的构造，以及五参数构造器的兼容性 |
| `IntegrationTest` | 插件目录为空时只运行核心检查、独立 JAR 的发现、README 链接行号、发行文件摘要、损坏的 ZIP、故障插件的隔离 |
| `PortabilityTest` | 大小写和 Unicode 冲突、保留名、警告、文件名编码、问题上限和排序 |
| `AutoFixTest` | 插件修复映射为可执行的改名或移除、一键修复后的新包和复查结果 |
| `SecretRuleTest` | 各类密钥和个人信息的命中、报告不显示明文、占位值不误报 |
| `SubmissionWorkflowTest` | 三种清单来源、改名、补交、移除、修复后复查、原包不变、条目损坏时拒绝 |
| `ReportViewTest` | 复查后通过的提示 |
| `WindowsIntegrityTest` | 判断程序是否以管理员权限运行，用于提示拖放受限 |

测试使用带 `main` 方法的 Java 类，通过 `require(条件, 说明)` 断言，不依赖测试框架。测试样例 ZIP 都由代码生成。

GitHub Actions（[.github/workflows/build.yml](.github/workflows/build.yml)）在每次 push 和 pull request 时，于 `windows-latest` 上安装 JDK 17 并执行 `./scripts/build.ps1 -Target Test`。

## 参与贡献

1. 从 `main` 拉出新分支，分支名写明主题，例如 `feat/secret-check`、`fix/manifest-parse`、`docs/readme`。
2. 提交信息使用 `类型(范围): 说明` 的格式，例如：
   - `feat(portability): 检测同名文件与目录冲突`
   - `fix(workbench): 插件通过项不再进入待办列表`
   - `docs: 更新 README`

   常用类型有 `feat`、`fix`、`docs`、`test`、`build`。
3. 提交前在本地运行 `build.ps1 -Target Test`，确认全部通过。新功能或修复需要附带测试。
4. 推送分支并发起 pull request，在描述中说明改动内容和验证方式。至少由一名组员审查，CI 通过后再合并。
5. 修改 `src/api` 中的公开接口时要保持向后兼容，已有插件不改代码也应能编译和运行。例如新增方法时提供默认实现，新增字段时保留原有的构造器。
6. 不要提交 `.build/`、IDE 配置以及任何密钥或个人信息。

课程小组还需要按任务书登记每位成员的贡献和 AI 使用的核验情况。

## 已知限制

- 插件不支持热加载，更换插件后需要重启程序。插件没有超时控制，也没有沙箱，请只使用可信来源的插件。
- 工作台只显示 `secret` 和 `portability` 两个插件的结果；`readme` 和 `release` 只在经典界面显示。
- 文件名编码检测只能判断文件名不是 UTF-8（此时已按 GB18030 读取），无法区分 GBK、CP437 等具体编码。文件内容（文本、图片等）的编码不在检查范围内。
- 改名或移动后的 ZIP 条目可能丢失 Unix 权限和符号链接标记。
- 目前只提供 Windows x64 发行包。

## 课程资料

任务书、项目方案和两份 Word 版方案见 [docs/课程资料](docs/课程资料)。

## 许可证

项目源代码采用 MIT 许可证，见 [LICENSE](LICENSE)。Windows 发行包中随附的 Java 运行环境带有自己的许可文件，位于 `runtime/legal/`。
