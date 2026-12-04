@echo off
powershell -NoProfile -File "%~dp0tools\restore-gradle-wrapper.ps1"
exit /b %errorlevel%
