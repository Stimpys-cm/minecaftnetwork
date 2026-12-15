' Abre el panel de Botanic Network en el navegador, ya con la sesion del dueno.
' Si el panel no esta encendido, lo enciende oculto primero (sin encender los servidores).
Option Explicit
Dim sh, fso, root, dir, linkFile, pidFile, i
Set sh = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
root = fso.GetParentFolderName(fso.GetParentFolderName(WScript.ScriptFullName))
dir = root & "\runtime\panel"
linkFile = dir & "\owner-link.txt"
pidFile = dir & "\panel.pid"

Function ReadAll(f)
  ReadAll = ""
  On Error Resume Next
  ReadAll = Trim(fso.OpenTextFile(f, 1).ReadAll)
End Function

Function PanelAlive()
  Dim pid, procs
  PanelAlive = False
  If Not fso.FileExists(pidFile) Or Not fso.FileExists(linkFile) Then Exit Function
  pid = ReadAll(pidFile)
  If pid = "" Or Not IsNumeric(pid) Then Exit Function
  Set procs = GetObject("winmgmts:\\.\root\cimv2").ExecQuery("SELECT ProcessId FROM Win32_Process WHERE ProcessId = " & pid & " AND Name = 'node.exe'")
  PanelAlive = (procs.Count > 0)
End Function

If Not PanelAlive() Then
  If fso.FileExists(linkFile) Then fso.DeleteFile linkFile, True
  sh.Run "wscript.exe """ & root & "\scripts\panel-oculto.vbs""", 0, False
  For i = 1 To 40
    WScript.Sleep 500
    If fso.FileExists(linkFile) Then Exit For
  Next
End If

If fso.FileExists(linkFile) Then
  sh.Run """" & ReadAll(linkFile) & """", 1, False
Else
  MsgBox "El panel no arranco. Mira runtime\panel\panel.log", 48, "Botanic Network"
End If
