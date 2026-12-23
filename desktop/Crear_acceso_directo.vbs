Option Explicit
Dim shell, fs, folder, python, paths, candidate, destination
Set shell = CreateObject("WScript.Shell")
Set fs = CreateObject("Scripting.FileSystemObject")
folder = fs.GetParentFolderName(WScript.ScriptFullName)

' Use the installed Python interpreter without a console window.
shell.CurrentDirectory = shell.ExpandEnvironmentStrings("%SystemRoot%\System32")
Set paths = shell.Exec(Chr(34) & fs.BuildPath(shell.CurrentDirectory, "where.exe") & Chr(34) & " pythonw.exe")
python = ""
Do Until paths.StdOut.AtEndOfStream
    candidate = paths.StdOut.ReadLine
    If InStr(1, candidate, "\WindowsApps\", vbTextCompare) = 0 Then
        If fs.FileExists(candidate) Then
            python = candidate
            Exit Do
        End If
    End If
Loop
If python = "" Then
    WScript.Echo "Install Python 3.8 or later with pythonw.exe on PATH."
    WScript.Quit 1
End If

Sub SaveShortcut(path)
    Dim shortcut
    Set shortcut = shell.CreateShortcut(path)
    If InStr(1, shortcut.Arguments, "--app-id=", vbTextCompare) > 0 Then Exit Sub
    shortcut.TargetPath = python
    shortcut.Arguments = "-I " & Chr(34) & fs.BuildPath(folder, "servidor.py") & Chr(34)
    shortcut.WorkingDirectory = folder
    shortcut.IconLocation = fs.BuildPath(folder, "assets\ClusivSpace.ico") & ",0"
    shortcut.Description = "Clusiv Space - Calendar and reminders"
    shortcut.Save
End Sub

For Each destination In Array("Desktop", "Programs")
    SaveShortcut fs.BuildPath(shell.SpecialFolders(destination), "Clusiv Space.lnk")
Next
' Windows and Chrome own the installed web app pin.
If Not WScript.Arguments.Named.Exists("silent") Then MsgBox "Clusiv Space shortcuts created on your desktop and Start menu.", vbInformation, "Clusiv Space"
