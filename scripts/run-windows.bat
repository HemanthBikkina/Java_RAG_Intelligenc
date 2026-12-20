@echo off
setlocal
if "%GEMINI_API_KEY%"=="" (
  echo ERROR: GEMINI_API_KEY is not set.
  echo Set it in PowerShell with:
  echo   $env:GEMINI_API_KEY="your-key"
  echo Then run this file again.
  pause
  exit /b 1
)
mvn spring-boot:run
