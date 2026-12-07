# Archive-Derector（提交包体检器）

面向准备提交课程项目的 Windows 用户。把待交 ZIP 拖到悬浮窗，再用材料清单核对目录和文件。报告中的修复操作可预览、可确认，导出的 ZIP 会自动复查。

## 打开与使用

1. 在资源管理器对 Windows x64 发行 ZIP 使用「全部解压」，保持应用目录完整，再从解压目录以普通权限双击 `ZipChecker.exe`。应用随附 Java 运行环境。
2. 点击悬浮窗展开完整窗口，也可以把待检查 ZIP 从资源管理器直接拖到悬浮窗。可拖动悬浮窗调整位置。
3. 选择材料清单来源。可以使用 ZIP 内的文本清单、单独选择本地清单文件，或者粘贴清单文字。有多份包内清单时，选择这次要用的那份。
4. 开始检测。报告显示 ZIP 可读取性、目录层级和材料检查结果。点开问题可查看包内路径、原因和可用操作。
5. 选择一项修复，查看将修改的路径后确认。补交或替换材料时选择本地原件或目录。每次修复另存为新的 ZIP，自动复查新包，原包可随时重新打开。检查和修复在本机运行。

可以用 `examples/manifest-example.zip` 体验包内清单、文件改名和缺件补交。样例需要补交 `project/LICENSE`，练习时可以选择发行目录的 `LICENSE`。`examples/manifest-example-fixed.zip` 可以用来查看修复后的报告。两份样例均为演示材料。

如果从压缩软件直接打开程序，程序可能继承该软件的管理员权限。这时 Windows 会限制普通资源管理器向窗口拖放。请从全部解压后的目录以普通权限启动，或在当前窗口点击「选择 ZIP」。

## 课程资料与演示样例

- 任务书、项目方案和两份 Word 方案见 [课程资料](docs/课程资料)。
- 仓库自带 [03_体检器演示.zip](examples/03_体检器演示.zip)，可复现目录多套一层、文件错名、缺件和多余文件。
- Windows x64 可运行包见 [GitHub Releases](https://github.com/gym12336/Archive-Derector/releases)。

## 怎么写材料清单

每行写一条清单路径。路径从提交目录内开始，包含实际的目录名、文件名和扩展名。文本清单使用 UTF-8，可保存为 TXT、Markdown 或 CSV。包内清单可命名为 `材料清单.txt` 或 `manifest.md`，也可以手动选条目。下面是使用显式外层目录和可选材料的例子。

```text
根目录: 03_项目名
project/README.md
project/LICENSE
project/docs/DESIGN.docx
可选: project/examples/
```

以 `/` 结尾的路径表示一个目录及其内容。文件可附上原件的 64 位十六进制 SHA-256，用 `路径 | 摘要` 写在同一行。有摘要时，工具可以在包内找出改过名字的同一份文件。候选不唯一或只有名称相近时，由用户确认原件。未列入清单的材料会提示确认。报告提供单个文件和常见工具目录的移除预览。

有确定要求时填写 `根目录`。层级修复的预览会显示将移动的包内路径。规定位置装错版本时，若包内能凭摘要找到唯一的正确原件，可确认替换。需要补入原件时，由组员准备并选择本地文件。

粘贴清单时也可以写成 `必交: project/README.md、project/docs/DESIGN.docx`。若材料说明只写了「设计文档」等名称，请补上文件路径后再检查。

改名或移动的 ZIP 条目可能丢失 Unix 权限和符号链接标记。涉及这些元数据的文件修复后，请在目标系统解压核对。

## 开发与独立插件

在 Windows 开发环境准备 JDK 17，从源码目录运行以下命令。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target Test
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target Run
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target Run -Classic -Zip .\examples\03_体检器演示.zip
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target Package
```

`Test` 编译源码并执行集成测试。`Run` 编译后直接从源码启动窗口，可用 `-Zip` 传入待检包、用 `-Classic` 打开会自动检查的原课程界面，不需要打包；关闭窗口后临时编译目录会自动清理。`Package` 还会在同级 `../release/` 生成 Windows 应用 ZIP。构建使用 JDK 自带工具，编译打开静态检查警告。

README 链接插件、发行文件核对插件、敏感信息检查插件和跨平台解压兼容插件保留在原课程检查入口。可从发行目录执行 `.\ZipChecker.exe --classic`，使用 `examples/example-issues.zip` 和 `examples/example-fixed.zip` 验证插件。四个插件均可分别构建，只依赖 `src/api` 的公开接口。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target ReadmePlugin
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target ReleasePlugin
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target SecretPlugin
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1 -Target PortabilityPlugin
```

插件产物位于 `.build/plugins/`。应用发布包自带这四项检查。敏感信息检查扫描包内文本中的密钥、令牌、口令和私钥文件名，报告不回显命中明文。从窗口打开插件目录，将单独构建的 JAR 放进去后重启应用。移出对应 JAR 再运行可以验证停用结果。插件使用 `META-INF/services/cn.zipchecker.api.CheckRule` 登记自己的实现，约定输入为只读包内文件视图和可选的对照文件，输出为带状态、位置和建议的检查结果。插件执行异常会显示为未完成，本次其他结果仍然可用。

工作台按材料清单核对后，也会把 `plugins/` 里发现的全部插件结论并入报告：每项插件一条状态，未通过项列为「需确认」。插件给出可执行修改的条目会标记「可修复」，工作台的「一键修复」可以先预览全部改名/移除，确认后另存新 ZIP 并自动复查。材料核对产生的修改仍需逐项确认，避免误删未列入清单但还要保留的文件。新增插件只需把 JAR 放进插件目录，不需要改核心源码。

跨平台解压兼容插件（`portability`）只读取归档内的文件名，检查同一份 ZIP 在 Windows、macOS 和 Linux 上解压时可能出问题的命名：仅大小写不同的路径、Unicode 归一化后重名、同名文件与目录冲突、Windows 保留设备名和非法字符、路径段结尾的点或空格、过长的路径或过深的层级、零宽与方向控制字符、`__MACOSX`、`.DS_Store`、`._*` 等 macOS 元数据，以及文件名是否为 UTF-8。文件名不是 UTF-8 时（旧版 Windows 压缩工具常用 GBK），Windows 上通常正常，但 macOS 会整包解压成乱码，所以会单独给出一条提示。出现严重冲突时该项判为有问题，只有提示性命名时判为警告。结果按包内路径排序，每类问题最多列出 100 条。归档会先去掉唯一的外层项目目录，所以路径长度和层级按去掉之后计算。同名文件与目录的归档在工作台打开阶段就会被直接拒绝，经典界面仍会由本项列出。

已知限制：编码检测依据打开归档时的回退结果，只能判断文件名不是 UTF-8（已按 GB18030 回退读取），无法区分 GBK、CP437 等具体编码；文件内容（文本、图片等）的编码不在检查范围内。

材料清单检查、ZIP 读取和修复导出位于 `src/core`，两个检查入口位于 `src/desktop`。课程小组可用分支提交改动，由队友审查，并按任务书登记贡献和 AI 核验。

项目源代码采用 MIT 许可证，见 [LICENSE](LICENSE)。随 Windows 发行物分发的 Java 运行环境附带自己的许可文件，位于 `runtime/legal/`。
