@echo off
chcp 65001
setlocal
cd /d "%~dp0"

set "JAR_FILE=target\junit-fast-runner.jar"
if not exist "%JAR_FILE%" (
    echo [ERROR] %JAR_FILE% が見つかりません。
    echo 先に mvn package を実行してビルドしてください。
    pause
    exit /b 1
)

where javac >nul 2>&1
if errorlevel 1 (
    echo [WARNING] PATH に javac が見つかりません。JRE ではなく JDK ^(Java 17 以上^) で起動してください。
)

start "" javaw -Dfile.encoding=UTF-8 -jar "%JAR_FILE%" %*
