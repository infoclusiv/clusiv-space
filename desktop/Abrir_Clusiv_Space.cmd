@echo off
cd /d "%~dp0"
where py.exe >nul 2>&1
if not errorlevel 1 (
    py -3 -c "import sys; assert sys.version_info >= (3,8)" >nul 2>&1
    if not errorlevel 1 (
        py -3 "%~dp0servidor.py"
        exit /b
    )
)
where python.exe >nul 2>&1
if not errorlevel 1 (
    python -c "import sys; assert sys.version_info >= (3,8)" >nul 2>&1
    if not errorlevel 1 (
        python "%~dp0servidor.py"
        exit /b
    )
)
powershell.exe -NoProfile -Command "Add-Type -AssemblyName PresentationFramework; [void][System.Windows.MessageBox]::Show('Install Python 3.8 or later from python.org and reopen Clusiv Space.','Clusiv Space')"
