# Run from the repository root after testing the candidate on the target emulators.
# Requires a preconfigured Android SDK and the existing testing keystore.
[CmdletBinding()]
param([string]$ExpectedSha256)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
if ($root -ne (Get-Location).Path) { throw 'Запустите из корня Life Hub.' }
if ($root -like 'C:\*') { throw 'Для сборки используйте диск S.' }
if (Test-Path -LiteralPath '.tools/env.ps1') { . .\.tools\env.ps1 }
if (!$env:ANDROID_HOME) { throw 'Не задан ANDROID_HOME.' }
$tools = Join-Path $env:ANDROID_HOME 'build-tools/35.0.0'
$source = Join-Path $root 'app/build/outputs/apk/beta/app-beta.apk'
$phone = Join-Path $root 'LifeHub.apk'
$hash = (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash
if (!$ExpectedSha256 -or $hash -ne $ExpectedSha256) {
    throw "Сначала проверьте сборку и передайте её SHA-256 через -ExpectedSha256. Текущий хеш $hash"
}
function Get-SignerDigest([string]$apk) {
    $cert = & (Join-Path $tools 'apksigner.bat') verify --print-certs $apk
    if ($LASTEXITCODE) { throw 'Ошибка проверки подписи.' }
    $line = ($cert | Select-String 'Signer #1 certificate SHA-256 digest: ([0-9a-fA-F]{64})')
    if (!$line) { throw 'Отпечаток сертификата отсутствует.' }
    return $line.Matches[0].Groups[1].Value
}
$identity = Get-SignerDigest $source
$expectedSigner = '840048194979c123ff3f7c61d8628c3619c46036d6b66a5e29985af0a4411eaf'
if ($identity -ne $expectedSigner -or !(Test-Path -LiteralPath $phone) -or $identity -ne (Get-SignerDigest $phone)) {
    throw 'Подпись не совпала с установленным каналом. Остановлено до замены файла.'
}
function Get-PhoneVersion([string]$apk, [bool]$candidate) {
    $info = & (Join-Path $tools 'aapt.exe') dump badging $apk
    if ($LASTEXITCODE -or $info[0] -notmatch "^package: name='dev\.lifehub\.alpha' versionCode='(\d+)'") {
        throw 'Не удалось проверить пакет или версию.'
    }
    $code = [long]$Matches[1]
    if ($candidate) {
        $allowed = @(
            'android.permission.POST_NOTIFICATIONS', 'android.permission.RECEIVE_BOOT_COMPLETED',
            'android.permission.INTERNET', 'android.permission.ACCESS_NETWORK_STATE',
            'android.permission.REQUEST_INSTALL_PACKAGES', 'android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION',
            'dev.lifehub.alpha.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
        )
        $permissions = @($info | ForEach-Object {
            if ($_ -match "^uses-permission[^:]*: name='([^']+)'") { $Matches[1] }
        })
        if ($info -match '^application-debuggable' -or
            $info[0] -notmatch "versionName='[0-9.]+-beta\.[0-9]+'" -or
            (Compare-Object -ReferenceObject $allowed -DifferenceObject $permissions -CaseSensitive)) {
            throw 'Проверьте режим beta, отсутствие отладки и точный список разрешений прямого канала.'
        }
    }
    return $code
}
$version = Get-PhoneVersion $source $true
$installed = Get-PhoneVersion $phone $false
if ($hash -eq (Get-FileHash -LiteralPath $phone).Hash) { "Эта сборка уже размещена в корне · $hash"; return }
if ($version -le $installed) { throw 'Для нового APK нужен больший versionCode.' }
[IO.Directory]::CreateDirectory((Join-Path $root '.tools')) | Out-Null
$stage = Join-Path $root ('.tools/' + [guid]::NewGuid().ToString() + '.apk')
Copy-Item -LiteralPath $source -Destination $stage
if ((Get-FileHash -LiteralPath $stage).Hash -ne $hash) { throw 'Повреждение копии.' }
$backup = Join-Path $root ('.tools/previous-' + $installed + '-' + [guid]::NewGuid().ToString() + '.apk')
[IO.File]::Replace($stage, $phone, $backup)
if ((Get-FileHash -LiteralPath $phone).Hash -ne $hash) { throw 'Проверка результата не прошла.' }
"LifeHub.apk  SHA-256 $hash"
"Сертификат SHA-256 $identity"
