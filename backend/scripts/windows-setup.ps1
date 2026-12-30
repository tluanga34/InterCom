# Run with "npm run windows-setup". Opens the firewall for the crew's phones, and starts InterComm
# whenever you sign in to Windows. Run "npm run windows-remove" to undo both.
param([switch]$Remove, [string]$User = "$env:USERDOMAIN\$env:USERNAME")
$ErrorActionPreference = 'Stop'

$admin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole(
  [Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $admin) {
  $arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`" -User `"$User`""
  if ($Remove) { $arguments += ' -Remove' }
  Write-Host 'Windows will ask for permission. The result appears in a new window.'
  Start-Process powershell.exe -Verb RunAs -ArgumentList $arguments
  exit
}

try {
  Get-NetFirewallRule -DisplayName 'InterComm TCP', 'InterComm UDP' -ErrorAction SilentlyContinue | Remove-NetFirewallRule
  Get-ScheduledTask -TaskName 'InterComm server' -ErrorAction SilentlyContinue | Unregister-ScheduledTask -Confirm:$false
  if ($Remove) {
    Write-Host 'Removed the firewall rules and the automatic start.'
  } else {
    # Only devices on the same network can connect.
    $rule = @{ Direction = 'Inbound'; Action = 'Allow'; Profile = 'Any'; RemoteAddress = 'LocalSubnet' }
    New-NetFirewallRule @rule -DisplayName 'InterComm TCP' -Protocol TCP -LocalPort 8080, 7880, 7881 | Out-Null
    New-NetFirewallRule @rule -DisplayName 'InterComm UDP' -Protocol UDP -LocalPort 7882, 7883 | Out-Null
    Write-Host 'Firewall: open for phones on the same network.'

    $script = Join-Path (Split-Path $PSScriptRoot) 'start.cmd'
    $action = New-ScheduledTaskAction -Execute 'cmd.exe' -Argument "/c start `"InterComm server`" /min `"$script`""
    $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable
    $principal = New-ScheduledTaskPrincipal -UserId $User -LogonType Interactive -RunLevel Limited
    Register-ScheduledTask -TaskName 'InterComm server' -Action $action -Settings $settings -Principal $principal `
      -Trigger (New-ScheduledTaskTrigger -AtLogOn -User $User) | Out-Null
    Write-Host "Start: InterComm starts when $User signs in, in a minimised window."
  }
} catch {
  Write-Host "Failed: $_" -ForegroundColor Red
}
Read-Host 'Press Enter to close'
