#Requires -Version 7.0
param([string]$OpenSsl)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (!$OpenSsl) {
    $OpenSsl = (Get-Command openssl -ErrorAction SilentlyContinue).Source
    if (!$OpenSsl) { $OpenSsl = Join-Path $env:ProgramFiles 'Git/usr/bin/openssl.exe' }
}
if (!(Test-Path -LiteralPath $OpenSsl -PathType Leaf)) { throw 'OpenSSL is required.' }

$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$live = Join-Path $root '.gradle/rc-live'
$raw = New-Item -ItemType Directory -Force -Path (Join-Path $live 'res/raw')
$tls = New-Item -ItemType Directory -Force -Path (Join-Path $live 'tls')
$ca = Join-Path $raw.FullName 'guest_usb_ca.pem'
$cert = Join-Path $tls.FullName 'localhost.crt'
$key = Join-Path $tls.FullName 'localhost.key'
$present = @(@($ca,$cert,$key) | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf })
if ($present.Count -eq 3) {
    & $OpenSsl verify -CAfile $ca -verify_hostname localhost $cert
    return
}
if ($present.Count -ne 0) { throw 'Local TLS is incomplete. Keep the existing files for inspection.' }

$transaction = [guid]::NewGuid().ToString('N')
$issuerKey = Join-Path $tls.FullName "$transaction-issuer.key"
$request = Join-Path $tls.FullName "$transaction-localhost.csr"
$extensions = Join-Path $tls.FullName "$transaction-localhost.ext"
try {
    @(
        'basicConstraints=critical,CA:FALSE'
        'keyUsage=critical,digitalSignature,keyEncipherment'
        'extendedKeyUsage=serverAuth'
        'subjectAltName=DNS:localhost'
    ) | Set-Content -LiteralPath $extensions -Encoding ascii
    $issuerArgs = @('req','-x509','-newkey','rsa:3072','-nodes','-days','30','-sha256',
        '-subj','/CN=LexiFlow USB Research CA','-addext','basicConstraints=critical,CA:TRUE,pathlen:0',
        '-addext','keyUsage=critical,keyCertSign,cRLSign','-keyout',$issuerKey,'-out',$ca)
    & $OpenSsl @issuerArgs 2>$null
    & $OpenSsl req -new -newkey rsa:2048 -nodes -sha256 -subj '/CN=localhost' -keyout $key -out $request 2>$null
    $serial = '0x' + [guid]::NewGuid().ToString('N')
    $certArgs = @('x509','-req','-in',$request,'-CA',$ca,'-CAkey',$issuerKey,'-set_serial',$serial,
        '-days','30','-sha256','-extfile',$extensions,'-out',$cert)
    & $OpenSsl @certArgs 2>$null
    & $OpenSsl verify -CAfile $ca -verify_hostname localhost $cert
} finally {
    foreach ($path in $issuerKey,$request,$extensions) {
        if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path }
    }
}
