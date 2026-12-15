' Enciende el panel de Botanic Network sin ninguna ventana (lo usa el arranque de Windows).
' Lo que el panel escribiria en su consola queda en runtime\panel\panel.log.
Option Explicit
Dim sh, fso, root, node, js, logDir, args, i
Set sh = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
root = fso.GetParentFolderName(fso.GetParentFolderName(WScript.ScriptFullName))
node = root & "\runtime\node\node.exe"
js = root & "\tools\panel\panel.js"
logDir = root & "\runtime\panel"
If Not fso.FileExists(node) Then
  MsgBox "Falta Node.js. Ejecuta primero scripts\setup.bat", 48, "Botanic Network"
  WScript.Quit 1
End If
If Not fso.FolderExists(logDir) Then fso.CreateFolder logDir
args = ""
For i = 0 To WScript.Arguments.Count - 1
  args = args & " " & WScript.Arguments(i)
Next
sh.CurrentDirectory = root
sh.Environment("PROCESS")("PANEL_NO_BROWSER") = "1"
' 0 = ventana oculta, False = no esperar.
sh.Run "cmd /d /c """"" & node & """ """ & js & """" & args & " >> """ & logDir & "\panel.log"" 2>&1""", 0, False
