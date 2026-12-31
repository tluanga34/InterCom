# Run with "npm run windows-setup". Opens the firewall for the crew's phones.
# Run "npm run windows-remove" to close it again. The server itself is started by hand, with "npm start".
param([switch]$Remove)
$ErrorActionPreference = 'Stop'

$admin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole(
  [Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $admin) {
  $arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
  if ($Remove) { $arguments += ' -Remove' }
  Write-Host 'Windows will ask for permission. The result appears in a new window.'
  Start-Process powershell.exe -Verb RunAs -ArgumentList $arguments
  exit
}

try {
  Get-NetFirewallRule -DisplayName 'InterComm TCP', 'InterComm UDP' -ErrorAction SilentlyContinue | Remove-NetFirewallRule
  # Older versions of this script also started InterComm at sign-in.
  Get-ScheduledTask -TaskName 'InterComm server' -ErrorAction SilentlyContinue | Unregister-ScheduledTask -Confirm:$false
  if ($Remove) {
    Write-Host 'Removed the firewall rules.'
  } else {
    # Only devices on the same network can connect.
    $rule = @{ Direction = 'Inbound'; Action = 'Allow'; Profile = 'Any'; RemoteAddress = 'LocalSubnet' }
    New-NetFirewallRule @rule -DisplayName 'InterComm TCP' -Protocol TCP -LocalPort 8080, 7880, 7881 | Out-Null
    New-NetFirewallRule @rule -DisplayName 'InterComm UDP' -Protocol UDP -LocalPort 7882, 7883 | Out-Null
    Write-Host 'Firewall: open for phones on the same network.'
  }
} catch {
  Write-Host "Failed: $_" -ForegroundColor Red
}
Read-Host 'Press Enter to close'
