@echo off
rem Windows runs this when you sign in, if "npm run windows-setup" has been run.
cd /d "%~dp0"
node scripts\start.ts && exit 0
pause
exit 1
