@echo off
echo 正在下载Gradle Wrapper...
powershell -Command "$ProgressPreference = 'SilentlyContinue'; Invoke-WebRequest -Uri 'https://github.com/nickmcdonnough/gradle-wrapper-jar/raw/main/gradle-wrapper.jar' -OutFile 'gradle\wrapper\gradle-wrapper.jar'"
echo Gradle Wrapper已修复！
echo 现在可以运行: gradlew assembleDebug
pause
