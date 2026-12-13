Option Explicit
Dim shell, fs, folder, shortcut
Set shell = CreateObject("WScript.Shell")
Set fs = CreateObject("Scripting.FileSystemObject")
folder = fs.GetParentFolderName(WScript.ScriptFullName)
Set shortcut = shell.CreateShortcut(fs.BuildPath(shell.SpecialFolders("Desktop"), "Clusiv Space.lnk"))
shortcut.TargetPath = fs.BuildPath(shell.ExpandEnvironmentStrings("%WINDIR%"), "System32\wscript.exe")
shortcut.Arguments = Chr(34) & fs.BuildPath(folder, "Abrir_Clusiv_Space.vbs") & Chr(34)
shortcut.WorkingDirectory = folder
shortcut.IconLocation = fs.BuildPath(folder, "ClusivSpace.ico") & ",0"
shortcut.Description = "Open Clusiv Space - Calendar and reminders"
shortcut.Save
MsgBox "Clusiv Space shortcut created on your desktop.", vbInformation, "Clusiv Space"
