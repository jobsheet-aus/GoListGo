@echo off
setlocal
python "%~dp0tools\android_release.py" %*
exit /b %errorlevel%
