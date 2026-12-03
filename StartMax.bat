@echo off
setlocal

title Max AI Assistant

REM Set UTF-8 console encoding
chcp 65001 >nul

REM Set the correct project working directory
cd /d "%~dp0"

REM Check whether the executable JAR exists
if not exist "target\MaxAI.jar" (
    echo ERROR: MaxAI.jar was not found.
    echo Please build the Maven project first.
    pause
    exit /b 1
)

REM Check Java availability
where java >nul 2>&1

if errorlevel 1 (
    echo ERROR: Java was not found.
    pause
    exit /b 1
)

REM Start Max AI Assistant
java ^
    "-Dfile.encoding=UTF-8" ^
    "-Dstdout.encoding=UTF-8" ^
    "-Dstderr.encoding=UTF-8" ^
    "-Dmax.forceEdgeTts=true" "-Dmax.allowSarvamFallback=true" ^
    -jar "target\MaxAI.jar"

REM Report unexpected application failure
if errorlevel 1 (
    echo.
    echo Max has stopped with an error.
    pause
)

endlocal