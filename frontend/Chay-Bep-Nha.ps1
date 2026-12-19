$ErrorActionPreference = 'Stop'

$frontend = $PSScriptRoot
$project = Split-Path -Parent $frontend
$backend = Join-Path $project 'backend'
$runDir = Join-Path $frontend '.bep-nha-run'

function Wait-ForCheck([string]$description, [int]$seconds, [scriptblock]$check) {
    $deadline = (Get-Date).AddSeconds($seconds)
    do {
        if (& $check) { return }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw "Timed out waiting for $description."
}

function Invoke-Adb {
    & $adb @args
    if ($LASTEXITCODE -ne 0) { throw 'ADB failed. Check the emulator window and allow USB debugging if prompted.' }
}

function Test-Backend {
    try {
        (Invoke-RestMethod 'http://127.0.0.1:8080/api/health' -TimeoutSec 2).status -eq 'UP'
    } catch { $false }
}

try {
    $sdk = $env:ANDROID_HOME
    if (!$sdk) { $sdk = $env:ANDROID_SDK_ROOT }
    if (!$sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
    $adb = Join-Path $sdk 'platform-tools\adb.exe'
    $emulator = Join-Path $sdk 'emulator\emulator.exe'
    if (!(Test-Path -LiteralPath $adb) -or !(Test-Path -LiteralPath $emulator)) {
        throw "Android SDK tools not found at $sdk. Set ANDROID_HOME to your SDK."
    }
    New-Item -ItemType Directory -Path $runDir -Force | Out-Null

    $sql = Get-Service MSSQLSERVER -ErrorAction SilentlyContinue
    if ($sql -and $sql.Status -ne 'Running' -and !$env:DB_URL) {
        Write-Host 'Starting SQL Server...'
        Start-Service MSSQLSERVER
    }

    if (!(Test-Backend)) {
        if (!$env:DB_URL) {
            $authDir = Join-Path $env:TEMP 'bepnha-jdbc-auth'
            if (!(Test-Path -LiteralPath (Join-Path $authDir 'mssql-jdbc_auth-13.2.1.x64.dll'))) {
                throw 'SQL Server Windows authentication DLL is missing. Configure DB_URL and your SQL login as described in README.md.'
            }
            $env:Path = "$authDir;$env:Path"
            $env:DB_URL = 'jdbc:sqlserver://localhost:1433;databaseName=CookingAppDB;encrypt=true;trustServerCertificate=true;integratedSecurity=true'
        }
        if (!$env:JWT_SECRET) {
            $keyFile = Join-Path $runDir 'jwt-key.txt'
            if (!(Test-Path -LiteralPath $keyFile)) {
                $bytes = New-Object byte[] 32
                $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
                try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
                Set-Content -LiteralPath $keyFile -Encoding Ascii -Value ([Convert]::ToBase64String($bytes))
            }
            $env:JWT_SECRET = (Get-Content -LiteralPath $keyFile -Raw).Trim()
        }
        Write-Host 'Starting Spring Boot...'
        Start-Process -FilePath $env:ComSpec -ArgumentList '/d /c mvnw.cmd -ntp spring-boot:run' -WorkingDirectory $backend -WindowStyle Hidden `
            -RedirectStandardOutput (Join-Path $runDir 'backend.log') -RedirectStandardError (Join-Path $runDir 'backend-error.log')
    }

    $ollamaDir = Join-Path $project '.ollama-local'
    $ollama = Join-Path $ollamaDir 'ollama.exe'
    try { $null = Invoke-RestMethod 'http://127.0.0.1:11434/api/tags' -TimeoutSec 2; $ollamaReady = $true }
    catch { $ollamaReady = $false }
    if (!$ollamaReady -and (Test-Path -LiteralPath $ollama)) {
        Write-Host 'Starting local Ollama...'
        $env:OLLAMA_HOST = '127.0.0.1:11434'
        $env:OLLAMA_NO_CLOUD = '1'
        $env:OLLAMA_VULKAN = '1'
        $env:OLLAMA_MODELS = Join-Path $ollamaDir 'models'
        Start-Process -FilePath $ollama -ArgumentList 'serve' -WorkingDirectory $ollamaDir -WindowStyle Hidden `
            -RedirectStandardOutput (Join-Path $runDir 'ollama.log') -RedirectStandardError (Join-Path $runDir 'ollama-error.log')
    } elseif (!$ollamaReady) {
        Write-Warning 'Local Ollama not found. The app can still run without local AI.'
    }

    $emulators = @(Invoke-Adb devices | Where-Object { $_ -match '^emulator-\d+\s' })
    if ($emulators.Count -gt 1) { throw 'More than one emulator is running. Leave one emulator open and retry.' }
    if ($emulators.Count -eq 0) {
        $avds = @(& $emulator -list-avds | Where-Object { $_.Trim() })
        if (!$avds.Count) { throw 'Create an Android virtual device in Android Studio Device Manager first.' }
        $avd = $avds[0]
        if ($avds -contains 'Pixel_8_Pro') { $avd = 'Pixel_8_Pro' }
        Write-Host "Opening emulator $avd..."
        Start-Process -FilePath $emulator -ArgumentList "-avd `"$avd`""
    }

    Wait-ForCheck 'backend on port 8080' 120 { Test-Backend }
    Write-Host 'Waiting for Android. Allow USB debugging on the emulator if prompted.'
    Wait-ForCheck 'Android emulator' 180 {
        $ready = @(Invoke-Adb devices | Where-Object { $_ -match '^emulator-\d+\s+device\s*$' })
        if ($ready.Count -ne 1) { return $false }
        $script:serial = ($ready[0] -split '\s+')[0]
        (Invoke-Adb -s $serial shell getprop sys.boot_completed) -eq '1'
    }
    Write-Host 'Building and installing Bep Nha...'
    Push-Location $frontend
    try {
        & .\gradlew.bat --console=plain :app:assembleDebug
        if ($LASTEXITCODE -ne 0) { throw 'Android build failed.' }
    } finally { Pop-Location }
    Invoke-Adb -s $serial install -r (Join-Path $frontend 'app\build\outputs\apk\debug\app-debug.apk')
    Invoke-Adb -s $serial shell am start -W -n 'com.cooking.app/.MainActivity'
    Write-Host 'Bep Nha is running.'
} catch {
    Write-Host $_.Exception.Message -ForegroundColor Red
    Write-Host "Service logs: $runDir"
    exit 1
}
