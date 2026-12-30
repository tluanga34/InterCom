@echo off
rem Runs InterComm and starts it again if it stops, such as after the network changes.
title InterComm server - close this window to stop it
cd /d "%~dp0"
set INTERCOMM_RESTARTS=1
:again
node src\main.ts
echo.
echo InterComm stopped. Starting it again in 5 seconds. Close this window to stop it.
timeout /t 5 /nobreak >nul
goto again
