# Builds bin\NewsDesk.exe with the csc.exe that ships with Windows (.NET Framework 4),
# so nothing needs installing. The sources must stay C# 5.
# Keep this file ASCII-only: Windows PowerShell 5.1 reads BOM-less files as ANSI.
#
#   powershell -ExecutionPolicy Bypass -File .\build.ps1
#   powershell -ExecutionPolicy Bypass -File .\build.ps1 -Check   (also reads every feed once into bin\check.txt)

param([switch]$Check)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path

$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (-not (Test-Path $csc)) { $csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework\v4.0.30319\csc.exe' }
if (-not (Test-Path $csc)) { throw "csc.exe (.NET Framework 4) not found under $env:WINDIR\Microsoft.NET" }

$bin = Join-Path $root 'bin'
New-Item -ItemType Directory -Force $bin | Out-Null
$exe = Join-Path $bin 'NewsDesk.exe'
if (Get-Process -Name NewsDesk -ErrorAction SilentlyContinue) { throw "NewsDesk is running: close it first (right-click its icon by the clock, Exit)" }

$sources = @(Get-ChildItem (Join-Path $root 'src') -Filter *.cs | ForEach-Object { $_.FullName })
$cscArgs = @('/nologo', '/target:winexe', '/platform:anycpu', '/optimize+', '/warn:4', '/codepage:65001', "/out:$exe",
   '/r:System.dll', '/r:System.Core.dll', '/r:System.Drawing.dll', '/r:System.Windows.Forms.dll',
   '/r:System.Xml.dll', '/r:System.Web.Extensions.dll',
   ('/resource:' + (Join-Path $root 'defaults\feeds.txt') + ',feeds.txt'),
   ('/resource:' + (Join-Path $root 'defaults\tags.txt') + ',tags.txt')) + $sources

$output = & $csc @cscArgs 2>&1
$output | ForEach-Object { "$_" }
if ($LASTEXITCODE -ne 0) { throw "build failed" }
$warnings = @($output | Where-Object { "$_" -match ': warning ' }).Count
"Built $exe ($warnings warnings)"

if ($Check) {
   $report = Join-Path $bin 'check.txt'
   $p = Start-Process -FilePath $exe -ArgumentList @('--check', "`"$report`"") -Wait -PassThru
   "Feed check: $($p.ExitCode) feed(s) failed; report in $report"
}
