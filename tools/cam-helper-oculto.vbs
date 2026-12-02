' Sobe o cam-helper sem janela. Log em %LOCALAPPDATA%\afinccam-helper.log
Set sh = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
dir = fso.GetParentFolderName(WScript.ScriptFullName)
logf = sh.ExpandEnvironmentStrings("%LOCALAPPDATA%") & "\afinccam-helper.log"
sh.Run "cmd /c node """ & dir & "\cam-helper.mjs"" > """ & logf & """ 2>&1", 0, False
