Option Explicit
Dim shell, fs, folder, command
Set shell = CreateObject("WScript.Shell")
Set fs = CreateObject("Scripting.FileSystemObject")
folder = fs.GetParentFolderName(WScript.ScriptFullName)
command = Chr(34) & shell.ExpandEnvironmentStrings("%ComSpec%") & Chr(34) & " /d /c " & Chr(34) & Chr(34) & fs.BuildPath(folder, "Abrir_Clusiv_Space.cmd") & Chr(34) & Chr(34)
shell.CurrentDirectory = folder
shell.Run command, 0, False
