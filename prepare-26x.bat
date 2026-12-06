@echo off
setlocal EnableExtensions
cd /d "%~dp0"

if not exist ".gradle" mkdir ".gradle"
set "LIST=.gradle\compat-targets.txt"
set "LOGDIR=logs\compatibility"
if not exist "%LOGDIR%" mkdir "%LOGDIR%"

echo Looking up Fabric API versions...
powershell.exe -NoProfile -Command "$ErrorActionPreference = 'Stop'; $catalog = Invoke-RestMethod -Uri 'https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/maven-metadata.xml' -TimeoutSec 30; $versions = $catalog.metadata.versioning.versions.version | Where-Object { $_ -match '^\d+\.\d+\.\d+\+26\.[123](\.\d+)?$' }; foreach ($mc in '26.1','26.1.1','26.1.2','26.2','26.3') { $api = $versions | Where-Object { $_.EndsWith('+' + $mc) } | Select-Object -Last 1; if (-not $api -and $mc -match '^26\.1\.\d+$') { $api = $versions | Where-Object { $_.EndsWith('+26.1') } | Select-Object -Last 1 }; if ($api) { Write-Output ($mc + ' ' + $api) } else { Write-Output ($mc + ' missing') } }" > "%LIST%" 2> "%LOGDIR%\fabric-api-metadata.log"
if errorlevel 1 (
    echo Could not download the Fabric API version list.
    echo Details: %LOGDIR%\fabric-api-metadata.log
    pause
    exit /b 1
)

set "FAILED=0"
for /f "usebackq tokens=1,2" %%A in ("%LIST%") do call :build %%A %%B

echo.
echo Results are saved in %LOGDIR%.
if "%FAILED%"=="0" (
    echo All targets built successfully. JARs are in build\targets.
) else (
    echo Some targets need fixes or additional dependencies. See the saved logs.
)
pause
exit /b %FAILED%

:build
set "MC=%~1"
set "API=%~2"
echo.
echo Minecraft %MC%, Fabric API %API%
if "%API%"=="missing" (
    echo No matching Fabric API version was found. > "%LOGDIR%\%MC%.log"
    set "FAILED=1"
    exit /b 0
)

echo Downloading dependencies and game assets, then building...
call gradlew.bat --continue --console=plain --project-cache-dir ".gradle/targets/%MC%" "-Ptarget_minecraft_version=%MC%" "-Pfabric_api_version=%API%" downloadAssets build > "%LOGDIR%\%MC%.log" 2>&1
if errorlevel 1 (
    echo Build failed. See %LOGDIR%\%MC%.log
    set "FAILED=1"
) else (
    echo Build passed.
)
exit /b 0
