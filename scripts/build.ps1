param(
    [ValidateSet('Test', 'Package', 'Run', 'ReadmePlugin', 'ReleasePlugin', 'SecretPlugin', 'PortabilityPlugin')]
    [string]$Target = 'Test',
    [ValidatePattern('^\d+\.\d+\.\d+$')]
    [string]$Version = '0.2.2',
    [string]$Zip = '',
    [switch]$Classic
)

$ErrorActionPreference = 'Stop'
$project = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$build = [IO.Directory]::CreateDirectory((Join-Path $project '.build')).FullName
$work = [IO.Directory]::CreateDirectory((Join-Path $build ([Guid]::NewGuid().ToString('N')))).FullName
$jvm = @{}

function Invoke-Jdk([string]$Tool, [string[]]$ToolArgs) {
    if (-not $jvm.ContainsKey($Tool)) {
        $fromHome = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin/$Tool.exe" }
        if ($fromHome -and (Test-Path -LiteralPath $fromHome -PathType Leaf)) {
            $jvm[$Tool] = $fromHome
        } else {
            $jvm[$Tool] = (Get-Command "$Tool.exe" -CommandType Application).Source
        }
    }
    & $jvm[$Tool] @ToolArgs
    if ($LASTEXITCODE -ne 0) {
        throw "$Tool exited with code $LASTEXITCODE."
    }
}

function Compile-Sources([string]$Source, [string]$Output, [string]$ClassPath = '') {
    [void][IO.Directory]::CreateDirectory($Output)
    $sources = @(Get-ChildItem -LiteralPath (Join-Path $project $Source) -Filter '*.java' -File -Recurse |
        Sort-Object FullName | Select-Object -ExpandProperty FullName)
    $arguments = @('--release', '17', '-encoding', 'UTF-8', '-Xlint:all', '-d', $Output)
    if ($ClassPath) {
        $arguments += @('-classpath', $ClassPath)
    }
    Invoke-Jdk 'javac' ($arguments + $sources)
}

function Build-Plugin([string]$Rule, [string]$Destination) {
    $classes = Join-Path $work "$Rule-classes"
    $resources = Join-Path $project "src/plugins/$Rule"
    Compile-Sources "src/plugins/$Rule" $classes $api
    Invoke-Jdk 'jar' @('--create', '--file', (Join-Path $Destination "$Rule-check.jar"),
        '-C', $classes, '.', '-C', $resources, 'META-INF')
}

try {
    $api = Join-Path $work 'api-classes'
    Compile-Sources 'src/api' $api

    if ($Target -in 'ReadmePlugin', 'ReleasePlugin', 'SecretPlugin', 'PortabilityPlugin') {
        $pluginOutput = [IO.Directory]::CreateDirectory((Join-Path $build 'plugins')).FullName
        $rule = @{
            ReadmePlugin = 'readme'
            ReleasePlugin = 'release'
            SecretPlugin = 'secret'
            PortabilityPlugin = 'portability'
        }[$Target]
        Build-Plugin $rule $pluginOutput
        Write-Host "Plugin: $pluginOutput\$rule-check.jar"
        return
    }

    $core = Join-Path $work 'core-classes'
    $desktop = Join-Path $work 'desktop-classes'
    $tests = Join-Path $work 'test-classes'
    $inputDir = [IO.Directory]::CreateDirectory((Join-Path $work 'app-input')).FullName
    $pluginDir = [IO.Directory]::CreateDirectory((Join-Path $work 'plugins')).FullName
    $fixtures = [IO.Directory]::CreateDirectory((Join-Path $work 'fixtures')).FullName
    $coreClassPath = @($api, $core) -join [IO.Path]::PathSeparator
    Compile-Sources 'src/core' $core $api
    Compile-Sources 'src/desktop' $desktop $coreClassPath
    Build-Plugin 'readme' $pluginDir
    Build-Plugin 'release' $pluginDir
    Build-Plugin 'secret' $pluginDir
    Build-Plugin 'portability' $pluginDir
    $desktopClassPath = @($api, $core, $desktop) -join [IO.Path]::PathSeparator
    if ($Target -eq 'Run') {
        # Start the window straight from the compiled sources; no packaging step.
        $arguments = @("-Dzipchecker.plugins=$pluginDir", '-cp', $desktopClassPath,
            'cn.zipchecker.desktop.Main')
        if ($Classic) {
            $arguments += '--classic'
        }
        if ($Zip) {
            $arguments += $Zip
        }
        Invoke-Jdk 'java' $arguments
        return
    }
    Compile-Sources 'test' $tests $desktopClassPath
    $faultClasses = Join-Path $work 'fault-classes'
    Compile-Sources 'test-plugin' $faultClasses $api
    Invoke-Jdk 'jar' @('--create', '--file', (Join-Path $fixtures 'fault.jar'),
        '-C', $faultClasses, '.', '-C', (Join-Path $project 'test-plugin'), 'META-INF')
    $testClassPath = @($api, $core, $desktop, $tests) -join [IO.Path]::PathSeparator
    Invoke-Jdk 'java' @('-cp', $testClassPath, 'cn.zipchecker.tests.FindingTest')
    Invoke-Jdk 'java' @('-cp', $testClassPath, 'cn.zipchecker.tests.IntegrationTest', $pluginDir, $fixtures)
    Invoke-Jdk 'java' @('-cp', $testClassPath, 'cn.zipchecker.tests.PortabilityTest', $pluginDir)
    Invoke-Jdk 'java' @('-cp', $testClassPath, 'cn.zipchecker.tests.PortabilityRulesTest', $pluginDir)
    Invoke-Jdk 'java' @('-cp', $testClassPath, 'cn.zipchecker.tests.AutoFixTest', $pluginDir)
    Invoke-Jdk 'java' @('-cp', $testClassPath, 'cn.zipchecker.tests.SecretRuleTest', $pluginDir, $fixtures)
    Invoke-Jdk 'java' @('-cp', $testClassPath, 'cn.zipchecker.tests.SubmissionWorkflowTest', $fixtures)
    Invoke-Jdk 'java' @('-Djava.awt.headless=true', '-cp', $testClassPath, 'cn.zipchecker.desktop.ReportViewTest')
    Invoke-Jdk 'java' @('-cp', $testClassPath, 'cn.zipchecker.desktop.WindowsIntegrityTest')

    if ($Target -eq 'Package') {
        $appJar = Join-Path $inputDir 'zip-checker.jar'
        Invoke-Jdk 'jar' @('--create', '--file', $appJar, '--main-class', 'cn.zipchecker.desktop.Main',
            '-C', $api, '.', '-C', $core, '.', '-C', $desktop, '.')
        $imageDir = Join-Path $work 'image'
        Invoke-Jdk 'jpackage' @('--type', 'app-image', '--name', 'ZipChecker',
            '--app-version', $Version, '--input', $inputDir, '--main-jar', 'zip-checker.jar',
            '--main-class', 'cn.zipchecker.desktop.Main', '--dest', $imageDir,
            '--add-modules', 'java.desktop,jdk.charsets,jdk.security.auth')

        $app = Join-Path $imageDir 'ZipChecker'
        # Keep the optional rule JARs out of the native launcher's class path.
        Copy-Item -LiteralPath $pluginDir -Destination (Join-Path $app 'app') -Recurse
        $examples = [IO.Directory]::CreateDirectory((Join-Path $app 'examples')).FullName
        foreach ($name in 'manifest-example.zip', 'manifest-example-fixed.zip', 'example-issues.zip', 'example-fixed.zip') {
            Copy-Item -LiteralPath (Join-Path $fixtures $name) -Destination $examples
        }
        foreach ($name in 'README.md', 'LICENSE') {
            Copy-Item -LiteralPath (Join-Path $project $name) -Destination $app
        }

        $destination = [IO.Directory]::CreateDirectory((Join-Path (Split-Path -Parent $project) 'release')).FullName
        $architecture = if ([Environment]::Is64BitOperatingSystem) { 'x64' } else { 'x86' }
        $artifact = "ZipChecker-$Version-windows-$architecture.zip"
        $stagedArchive = Join-Path $work $artifact
        for ($attempt = 1; $attempt -le 5; $attempt++) {
            try {
                Compress-Archive -LiteralPath $app -DestinationPath $stagedArchive -CompressionLevel Optimal -Force
                break
            } catch {
                if ($attempt -eq 5) { throw }
                Start-Sleep -Seconds 2
            }
        }
        $artifactPath = Join-Path $destination $artifact
        Copy-Item -LiteralPath $stagedArchive -Destination $artifactPath -Force
        Write-Host "Package: $artifactPath"
        Write-Host "SHA-256: $((Get-FileHash -LiteralPath $artifactPath -Algorithm SHA256).Hash.ToLowerInvariant())"
    }
} finally {
    $resolvedWork = (Resolve-Path -LiteralPath $work).Path
    $prefix = $build.TrimEnd([IO.Path]::DirectorySeparatorChar) + [IO.Path]::DirectorySeparatorChar
    if ($resolvedWork.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $resolvedWork -Recurse -Force
    }
}
