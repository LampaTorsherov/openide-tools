# OpenIDE P0 binary inventory. Windows PowerShell 5.1 / PowerShell 7.
# Reads the installed distribution, never launches IDE/tools or contacts network.
param(
    [string]$IdeHome,
    [string]$OutputPath = (Join-Path (Get-Location) 'openide-inventory.json')
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

if (-not $IdeHome) {
    $candidates = @(Get-Process -ErrorAction SilentlyContinue | Where-Object { $_.ProcessName -match '^(openide|idea)(64)?$' } | ForEach-Object {
        try { if ($_.Path) { Split-Path (Split-Path $_.Path -Parent) -Parent } } catch {}
    } | Sort-Object -Unique | Where-Object { Test-Path -LiteralPath (Join-Path $_ 'product-info.json') })
    if ($candidates.Count -ne 1) {
        throw 'Start one OpenIDE instance or pass -IdeHome "C:\path\to\OpenIDE" explicitly.'
    }
    $IdeHome = $candidates[0]
}
$root = (Resolve-Path -LiteralPath $IdeHome).Path.TrimEnd('\','/')
$info = Get-Content -LiteralPath (Join-Path $root 'product-info.json') -Raw | ConvertFrom-Json
function Relative([string]$path) { $path.Substring($root.Length).TrimStart('\','/').Replace('\','/') }

# Record API classes (not their bytecode), descriptor locations and selected declarations.
$apiPattern = '(^com/intellij/(platform/(eel|ijent|lsp|remoteDev|remoteDevelopment|frontend|backend|rpc|rd)(/|[A-Z])|execution/(target|wsl|ssh)/|openapi/vfs/|openapi/projectRoots/|xdebugger/)|^com/jetbrains/(gateway|client|remoteDev|go)/|^org/jetbrains/plugins/(terminal|go)/|^com/redhat/devtools/lsp4ij/)'
$focusPattern = '(?i)(eel|ijent|remote.?dev|remote.?development|remote.?agent|remote.?server|remote.?target|ssh|gateway|frontend|backend|split.?mode|lsp4ij|language.?server|(^|[./_-])lsp([./_-]|$)|(^|[./_-])dap([./_-]|$)|(^|[./_-])go(lang)?([./_-]|$)|xdebugger)'
$classes = New-Object 'System.Collections.Generic.List[object]'
$descriptors = New-Object 'System.Collections.Generic.List[object]'
$errors = New-Object 'System.Collections.Generic.List[object]'
$archives = @(foreach ($dir in @('lib','plugins')) {
    $p = Join-Path $root $dir
    if (Test-Path -LiteralPath $p) { Get-ChildItem -LiteralPath $p -File -Recurse -Filter '*.jar' }
})
foreach ($jar in $archives) {
    $rel = Relative $jar.FullName
    $zip = $null
    try {
        $zip = [IO.Compression.ZipFile]::OpenRead($jar.FullName)
        $hits = @($zip.Entries | Where-Object { $_.FullName.EndsWith('.class') -and $_.FullName -notmatch '\$' -and $_.FullName -match $apiPattern } | ForEach-Object { $_.FullName })
        if ($hits.Count) { $classes.Add([ordered]@{ jar = $rel; classes = $hits }) }
        foreach ($entry in $zip.Entries) {
            $name = $entry.FullName
            if ($name -notmatch '^META-INF/.+\.xml$' -or $entry.Length -gt 4194304) { continue }
            $reader = New-Object System.IO.StreamReader($entry.Open())
            try { $xmlText = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($name -eq 'META-INF/plugin.xml' -or $name -match $focusPattern -or $xmlText -match $focusPattern) {
                # Retain declarations matching the topic; plugin.xml retains ID/dependency metadata.
                $settings = New-Object System.Xml.XmlReaderSettings
                $settings.DtdProcessing = [System.Xml.DtdProcessing]::Prohibit
                $settings.XmlResolver = $null
                $sr = New-Object System.IO.StringReader($xmlText)
                $xr = $null
                try {
                    $xr = [System.Xml.XmlReader]::Create($sr, $settings)
                    $doc = New-Object System.Xml.XmlDocument
                    $doc.XmlResolver = $null
                    $doc.Load($xr)
                    $nodes = @($doc.SelectNodes('//*[local-name()="id" or local-name()="name" or local-name()="version" or local-name()="depends" or local-name()="module" or local-name()="plugin" or local-name()="extensionPoint" or local-name()="include" or parent::*[local-name()="extensions" or local-name()="content" or local-name()="dependencies"]]') | ForEach-Object {
                        $n = $_
                        if (($name -eq 'META-INF/plugin.xml' -and $n.LocalName -in @('id','name','version','depends','module','plugin','include')) -or $name -match $focusPattern -or $n.OuterXml -match $focusPattern) { $n.OuterXml }
                    })
                    if ($nodes.Count -or $name -eq 'META-INF/plugin.xml') { $descriptors.Add([ordered]@{jar=$rel; entry=$name; declarations=$nodes}) }
                } catch { $errors.Add([ordered]@{jar=$rel; entry=$name; error=$_.Exception.GetType().Name}) }
                finally { if ($xr) { $xr.Dispose() }; $sr.Dispose() }
            }
        }
    } catch { $errors.Add([ordered]@{jar=$rel; error=$_.Exception.GetType().Name}) }
    finally { if ($zip) { $zip.Dispose() } }
}
$files = @(foreach ($dir in @('bin','lib','plugins')) {
    $p = Join-Path $root $dir
    if (Test-Path -LiteralPath $p) { Get-ChildItem -LiteralPath $p -File -Recurse | Where-Object { $_.Name -match $focusPattern } | ForEach-Object { Relative $_.FullName } }
})
$report = [ordered]@{
    schema = 1
    product = [ordered]@{ name=$info.name; version=$info.version; buildNumber=$info.buildNumber; productCode=$info.productCode; dataDirectoryName=$info.dataDirectoryName; bundledPlugins=$info.bundledPlugins; modules=$info.modules; layout=$info.layout }
    expectedBuild = '263.7307.200.5'
    scannedJarCount = $archives.Count
    jarPaths = @($archives | ForEach-Object { Relative $_.FullName })
    relevantFiles = $files
    classes = $classes.ToArray()
    descriptors = $descriptors.ToArray()
    errors = $errors.ToArray()
}
$report | ConvertTo-Json -Depth 40 | Set-Content -LiteralPath $OutputPath -Encoding UTF8
Write-Host "Build: $($info.buildNumber) | JARs: $($archives.Count) | Class groups: $($classes.Count) | Descriptor groups: $($descriptors.Count) | Errors: $($errors.Count)"
Write-Host "Report: $OutputPath"
