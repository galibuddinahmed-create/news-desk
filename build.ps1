# Builds NewsDesk for Windows with the csc.exe that ships with Windows (.NET Framework 4),
# so nothing needs installing. The sources must stay C# 5.
#   bin\NewsDesk.ico        the icon, drawn here at every Windows size
#   bin\NewsDesk.exe        the app
#   bin\NewsDesk-Setup.exe  the installer (NewsDesk.exe inside)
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
$setup = Join-Path $bin 'NewsDesk-Setup.exe'
$ico = Join-Path $bin 'NewsDesk.ico'
foreach ($p in Get-Process -Name NewsDesk -ErrorAction SilentlyContinue) {
   if ($p.Path -and $p.Path -ieq $exe) { throw "NewsDesk is running from bin: close it first (right-click its icon by the clock, Exit)" }
}
$version = [regex]::Match((Get-Content (Join-Path $root 'src\Program.cs') -Raw), 'const string Version = "([^"]+)"').Groups[1].Value
if (-not $version) { throw 'Version not found in src\Program.cs' }

#+------------------------------------------------------------------+
#| The icon: a blue rounded square with a white N (the same as the  |
#| window draws for itself). DIB frames up to 128 px, PNG at 256.   |
#+------------------------------------------------------------------+
Add-Type -AssemblyName System.Drawing
function Draw-Icon([int]$s) {
   $b = New-Object System.Drawing.Bitmap $s, $s
   $g = [System.Drawing.Graphics]::FromImage($b)
   $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
   $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
   $g.Clear([System.Drawing.Color]::Transparent)
   $r = $s / 4.5
   $d = $r * 2
   $e = $s - 1
   $p = New-Object System.Drawing.Drawing2D.GraphicsPath
   $p.AddArc(0, 0, $d, $d, 180, 90)
   $p.AddArc($e - $d, 0, $d, $d, 270, 90)
   $p.AddArc($e - $d, $e - $d, $d, $d, 0, 90)
   $p.AddArc(0, $e - $d, $d, $d, 90, 90)
   $p.CloseFigure()
   $top = [System.Drawing.Color]::FromArgb(40, 120, 210)
   $bot = [System.Drawing.Color]::FromArgb(15, 70, 150)
   $brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush (New-Object System.Drawing.Rectangle 0, 0, $s, $s), $top, $bot, 90
   $g.FillPath($brush, $p)
   $f = New-Object System.Drawing.Font 'Segoe UI', ([single]($s * 0.62)), ([System.Drawing.FontStyle]::Bold), ([System.Drawing.GraphicsUnit]::Pixel)
   $sf = New-Object System.Drawing.StringFormat
   $sf.Alignment = [System.Drawing.StringAlignment]::Center
   $sf.LineAlignment = [System.Drawing.StringAlignment]::Center
   $g.DrawString('N', $f, [System.Drawing.Brushes]::White, (New-Object System.Drawing.RectangleF 0, ([single]($s * 0.03)), $s, $s), $sf)
   $g.Dispose(); $brush.Dispose(); $f.Dispose(); $p.Dispose()
   return $b
}
function Dib-Bytes($bmp) {
   $s = $bmp.Width
   $ms = New-Object System.IO.MemoryStream
   $w = New-Object System.IO.BinaryWriter $ms
   $w.Write([UInt32]40); $w.Write([Int32]$s); $w.Write([Int32]($s * 2)); $w.Write([UInt16]1); $w.Write([UInt16]32)
   $w.Write([UInt32]0); $w.Write([UInt32]0); $w.Write([Int32]0); $w.Write([Int32]0); $w.Write([UInt32]0); $w.Write([UInt32]0)
   for ($y = $s - 1; $y -ge 0; $y--) {
      for ($x = 0; $x -lt $s; $x++) {
         $c = $bmp.GetPixel($x, $y)
         $w.Write([byte]$c.B); $w.Write([byte]$c.G); $w.Write([byte]$c.R); $w.Write([byte]$c.A)
      }
   }
   $row = [int]([Math]::Ceiling($s / 32.0) * 4)
   $w.Write((New-Object byte[] ($row * $s)))   # AND mask: all clear, the alpha channel decides
   $w.Flush()
   return ,$ms.ToArray()
}
function Write-Icon($path) {
   $sizes = @(16, 20, 24, 32, 40, 48, 64, 128, 256)
   $frames = @()
   foreach ($s in $sizes) {
      $b = Draw-Icon $s
      if ($s -ge 256) {
         $ms = New-Object System.IO.MemoryStream
         $b.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
         $frames += ,$ms.ToArray()
      }
      else { $frames += ,(Dib-Bytes $b) }
      $b.Dispose()
   }
   $fs = [System.IO.File]::Create($path)
   $w = New-Object System.IO.BinaryWriter $fs
   $w.Write([UInt16]0); $w.Write([UInt16]1); $w.Write([UInt16]$sizes.Count)
   $offset = 6 + 16 * $sizes.Count
   for ($i = 0; $i -lt $sizes.Count; $i++) {
      $s = $sizes[$i]
      $w.Write([byte]($s % 256)); $w.Write([byte]($s % 256)); $w.Write([byte]0); $w.Write([byte]0)
      $w.Write([UInt16]1); $w.Write([UInt16]32); $w.Write([UInt32]$frames[$i].Length); $w.Write([UInt32]$offset)
      $offset += $frames[$i].Length
   }
   foreach ($fr in $frames) { $w.Write($fr) }
   $w.Close()
}
Write-Icon $ico

function Invoke-Csc($cscArgs) {
   $output = & $csc @cscArgs 2>&1
   $output | ForEach-Object { "$_" }
   if ($LASTEXITCODE -ne 0) { throw "build failed" }
   return @($output | Where-Object { "$_" -match ': warning ' }).Count
}
$refs = @('/r:System.dll', '/r:System.Core.dll', '/r:System.Drawing.dll', '/r:System.Windows.Forms.dll')

# the app
$sources = @(Get-ChildItem (Join-Path $root 'src') -Filter *.cs | ForEach-Object { $_.FullName })
$w1 = Invoke-Csc (@('/nologo', '/target:winexe', '/platform:anycpu', '/optimize+', '/warn:4', '/codepage:65001', "/out:$exe",
   "/win32icon:$ico", "/resource:$ico,NewsDesk.ico",
   ('/resource:' + (Join-Path $root 'defaults\feeds.txt') + ',feeds.txt'),
   ('/resource:' + (Join-Path $root 'defaults\tags.txt') + ',tags.txt'),
   '/r:System.Xml.dll', '/r:System.Web.Extensions.dll') + $refs + $sources)

# the installer, with the app inside
$info = Join-Path $bin 'SetupInfo.cs'
$infoText = "// written by build.ps1`r`n" +
   "[assembly: System.Reflection.AssemblyTitle(`"NewsDesk Setup`")]`r`n" +
   "[assembly: System.Reflection.AssemblyProduct(`"NewsDesk`")]`r`n" +
   "[assembly: System.Reflection.AssemblyInformationalVersion(`"$version`")]`r`n" +
   "[assembly: System.Reflection.AssemblyFileVersion(`"$version.0.0`")]`r`n" +
   "static class SetupInfo { public const string Version = `"$version`"; }`r`n"
[System.IO.File]::WriteAllText($info, $infoText)
$w2 = Invoke-Csc (@('/nologo', '/target:winexe', '/platform:anycpu', '/optimize+', '/warn:4', '/codepage:65001', "/out:$setup",
   "/win32icon:$ico", "/resource:$exe,NewsDesk.exe") + $refs + @((Join-Path $root 'installer\Setup.cs'), $info))

"Built NewsDesk $version ($w1 warnings) and its installer ($w2 warnings):"
"  $exe"
"  $setup  ({0:N0} KB)" -f ((Get-Item $setup).Length / 1KB)

if ($Check) {
   $report = Join-Path $bin 'check.txt'
   $p = Start-Process -FilePath $exe -ArgumentList @('--check', "`"$report`"") -Wait -PassThru
   "Feed check: $($p.ExitCode) feed(s) failed; report in $report"
}
