$ErrorActionPreference = "Stop"

$AppDir = "D:\Antigravity\scratch\global-disaster-command"
$BatchPath = Join-Path $AppDir "launch_app.bat"
$ShortcutPath = "C:\Users\aakwa\Desktop\Global Disaster Command.lnk"

$WshShell = New-Object -ComObject WScript.Shell
$Shortcut = $WshShell.CreateShortcut($ShortcutPath)
$Shortcut.TargetPath = "cmd.exe"
$Shortcut.Arguments = "/c `"$BatchPath`""
$Shortcut.WorkingDirectory = $AppDir
$Shortcut.WindowStyle = 7
$Shortcut.Description = "Launch AegisGlobe Global Disasters Command Center"

$ChromeExe = "C:\Program Files\Google\Chrome\Application\chrome.exe"
if (Test-Path $ChromeExe) {
    $Shortcut.IconLocation = "$ChromeExe,0"
}

$Shortcut.Save()
Write-Output "Created shortcut: $ShortcutPath"
