@echo off
cd /d "%~dp0"
if exist ".venv\Scripts\pythonw.exe" (start "" ".venv\Scripts\pythonw.exe" DashCamPc.py) else (start "" pythonw DashCamPc.py)
