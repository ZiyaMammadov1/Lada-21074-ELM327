@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0obd-test.ps1" -Vaz -Demo
pause
