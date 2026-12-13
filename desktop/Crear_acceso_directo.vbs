Option Explicit
Dim shell, fs, folder, shortcut
Set shell = CreateObject("WScript.Shell")
Set fs = CreateObject("Scripting.FileSystemObject")
folder = fs.GetParentFolderName(WScript.ScriptFullName)
Set shortcut = shell.CreateShortcut(fs.BuildPath(shell.SpecialFolders("Desktop"), "FlowSpace.lnk"))
shortcut.TargetPath = fs.BuildPath(shell.ExpandEnvironmentStrings("%WINDIR%"), "System32\wscript.exe")
shortcut.Arguments = Chr(34) & fs.BuildPath(folder, "Abrir_FlowSpace.vbs") & Chr(34)
shortcut.WorkingDirectory = folder
shortcut.IconLocation = fs.BuildPath(folder, "FlowSpace.ico") & ",0"
shortcut.Description = "Open FlowSpace - Calendar and reminders"
shortcut.Save
MsgBox "FlowSpace shortcut created on your desktop.", vbInformation, "FlowSpace"
