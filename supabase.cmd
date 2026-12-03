@echo off
setlocal DisableDelayedExpansion

set "CREDENTIALS=D:\Credentials\GoListGo\Environment\.env.local"
set "CLI=%~dp0node_modules\supabase\dist\supabase.js"

if not exist "%CREDENTIALS%" (
    echo Supabase credentials file not found
    exit /b 1
)

if not exist "%CLI%" (
    echo Project Supabase CLI not found. Run npm ci
    exit /b 1
)

set "SUPABASE_ACCESS_TOKEN="

for /f "usebackq tokens=1,* delims==" %%A in ("%CREDENTIALS%") do (
    if /i "%%A"=="SUPABASE_ACCESS_TOKEN" set "SUPABASE_ACCESS_TOKEN=%%B"
)

if not defined SUPABASE_ACCESS_TOKEN (
    echo Supabase access token not found in credentials file
    exit /b 1
)

pushd "%~dp0"
if errorlevel 1 exit /b 1

node "%CLI%" %*
set "RESULT=%ERRORLEVEL%"

popd
exit /b %RESULT%