if (-not $env:GEMINI_API_KEY) {
    Write-Host "Set GEMINI_API_KEY first:" -ForegroundColor Yellow
    Write-Host '$env:GEMINI_API_KEY = "YOUR_KEY"'
    exit 1
}
mvn spring-boot:run
