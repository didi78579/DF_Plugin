# 테스트 서버 실행 (콘솔 한글 깨짐 방지를 위해 UTF-8 코드페이지 사용)
# 서버 콘솔에 stop 을 입력하면 최신 코드로 다시 빌드해서 같은 창에서 자동으로 다시 켭니다.
# 완전히 끄려면 서버가 꺼진 뒤 5초 안에 Ctrl+C 를 누르세요.
chcp 65001 > $null
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'

while ($true) {
    & .\gradlew.bat runServer
    Write-Host ""
    Write-Host "[테스트 서버] 서버가 꺼졌습니다. 5초 뒤 최신 코드로 다시 빌드해서 켭니다. (완전히 끄려면 Ctrl+C)"
    Start-Sleep -Seconds 5
}
