# 테스트 서버 실행 (콘솔 한글 깨짐 방지를 위해 UTF-8 코드페이지 사용)
chcp 65001 > $null
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
& .\gradlew.bat runServer
