<#
.SYNOPSIS
  Programa la copia de seguridad diaria en el Programador de tareas de Windows.
  Uso: scripts\schedule-backup.bat            (crea o actualiza la tarea, todos los días a las 4:00)
       scripts\schedule-backup.bat -Remove    (quita la tarea)
#>
param([switch]$Remove, [string]$At = '04:00')
$name = 'MinecaftNetwork-Backup'
if ($Remove) {
    Unregister-ScheduledTask -TaskName $name -Confirm:$false -ErrorAction SilentlyContinue
    Write-Host "Tarea $name quitada." -ForegroundColor Green
    return
}
$script = Join-Path $PSScriptRoot 'backup.ps1'
$action  = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -ExecutionPolicy Bypass -File `"$script`""
$trigger = New-ScheduledTaskTrigger -Daily -At $At
Register-ScheduledTask -TaskName $name -Action $action -Trigger $trigger -Description 'Copia diaria de Minecaft Network' -Force | Out-Null
Write-Host "Tarea $name programada todos los días a las $At." -ForegroundColor Green
