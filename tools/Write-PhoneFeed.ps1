# PowerShell 7 on the Windows signing workstation, after committing the tested APK.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^[0-9A-Fa-f]{64}$')][string]$ExpectedSha256,
    [Parameter(Mandatory)][ValidateLength(1,420)][string]$Notes
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
if ($root -ne (Get-Location).Path -or $root -like 'C:\*') { throw 'Запустите из корня проекта на S.' }
if ($Notes -match '[\p{Cc}]') { throw 'Описание должно занимать одну строку.' }
. .\.tools\env.ps1
$path = Join-Path $root 'LifeHub.apk'
$hash = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
if ($hash -ne $ExpectedSha256) { throw 'Сверьте хеш APK.' }
$commit = git rev-parse --verify HEAD
$artifact = git rev-parse --verify HEAD:LifeHub.apk
if ($commit -cnotmatch '^[a-f0-9]{40}$' -or $artifact -ne (git hash-object --no-filters LifeHub.apk)) {
    throw 'Сначала зафиксируйте проверенную сборку в Git.'
}
# Re-check the channel, manifest permissions, signing certificate and compiled candidate.
& (Join-Path $PSScriptRoot 'Stage-Phone.ps1') -ExpectedSha256 $hash
$aapt = Join-Path $env:ANDROID_HOME 'build-tools/35.0.0/aapt.exe'
$info = & $aapt dump badging $path
if ($LASTEXITCODE -or $info[0] -cnotmatch "^package: name='dev\.lifehub\.alpha' versionCode='([0-9]+)' versionName='([0-9.]+-beta\.[0-9]+)'") {
    throw 'Неверный канал или номер сборки.'
}
$code = $Matches[1]
$name = $Matches[2]
$abiLine = @($info -match '^native-code:')[0]
$abis = [regex]::Matches($abiLine,"'([a-z0-9_-]+)'") | ForEach-Object { $_.Groups[1].Value }
if (-not $abis -or !($info -match "^sdkVersion:'26'$") -or !($info -match "^targetSdkVersion:'37'$")) {
    throw 'Проверьте ABI и Android SDK.'
}
$size = (Get-Item -LiteralPath $path).Length
if ($size -gt 128MB) { throw 'APK превышает лимит обновления.' }
$cert = '840048194979c123ff3f7c61d8628c3619c46036d6b66a5e29985af0a4411eaf'
$issued = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$expires = $issued + 120 * 86400
$notes64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($Notes))
$lines = @('lifehub-update-v1-p256','beta','dev.lifehub.alpha',$code,$name,'26',($abis -join ','),
    $commit,$size,$hash,$cert,$issued,$expires,$notes64,'')
$content = $lines -join "`n"
$data = [Text.Encoding]::ASCII.GetBytes($content)
$keyPath = Join-Path $root '.tools/signing/beta-update-p256.dpapi'
$public = 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEqpX9dAN5zVhgTXajfMdXLg4s/Ia5mbad6R6tRI99Z3hAYr80D+YlAJw+W7E0RCcRmWhyzI455yV1LdVwv9RFiQ=='
$key = [Security.Cryptography.ECDsa]::Create()
try {
    $clear = [Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($keyPath),
        $null,[Security.Cryptography.DataProtectionScope]::CurrentUser)
    $read = 0
    try { $key.ImportPkcs8PrivateKey($clear,[ref]$read) } finally { [Array]::Clear($clear) }
    if ([Convert]::ToBase64String($key.ExportSubjectPublicKeyInfo()) -cne $public) {
        throw 'Ключ метаданных не совпал с ключом приложения.'
    }
    $digest = [Security.Cryptography.HashAlgorithmName]::SHA256
    $der = [Security.Cryptography.DSASignatureFormat]::Rfc3279DerSequence
    $signature = $key.SignData($data,$digest,$der)
    if (!$key.VerifyData($data,$signature,$digest,$der)) { throw 'Не удалось проверить подпись.' }
} finally { $key.Dispose() }
$dir = Join-Path $root 'updates'
[IO.Directory]::CreateDirectory($dir) | Out-Null
$out = Join-Path $dir 'beta.v1'
if (Test-Path -LiteralPath $out) {
    $prev = [IO.File]::ReadAllLines($out)
    if ([long]$prev[4] -gt [long]$code -or ([long]$prev[4] -eq [long]$code -and $prev[10] -ne $hash)) {
        throw 'Повторный выпуск с изменённым файлом или понижение версии запрещены.'
    }
}
[IO.File]::WriteAllText($out,([Convert]::ToBase64String($signature)+"`n"+$content),[Text.Encoding]::ASCII)
"Подписан канал beta, версия $name ($code). APK закреплён за коммитом $commit."
