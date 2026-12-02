<#
 Local TLS MQTT broker for two Android emulators WITHOUT Docker.
 Prerequisites: Eclipse Mosquitto Windows + OpenSSL (Git for Windows or PATH).
 Run: .\scripts\local-mqtt-windows.ps1 start
#>
param(
  [ValidateSet('start','stop','status','add-user')]
  [string]$Action='start',
  [ValidatePattern('^[A-Za-z0-9_-]{1,128}$')]
  [string]$Uid='demo-neighbor'
)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
$lab=Join-Path $root '.local-mqtt\windows'
$certs=Join-Path $lab 'certs'
$credentialsPath=Join-Path $lab 'credentials.json'
$passwordsPath=Join-Path $lab 'passwords'
$pidPath=Join-Path $lab 'broker.pid'
$configPath=Join-Path $lab 'mosquitto.conf'

function Find-Tool([string]$name,[string[]]$candidates) {
  $found=Get-Command $name -ErrorAction SilentlyContinue
  if($found) { return $found.Source }
  foreach($p in $candidates) {
    if($p -and (Test-Path $p -PathType Leaf)) { return (Resolve-Path $p).Path }
  }
  throw "No se encontró $name. Instala Mosquitto con winget install -e --id EclipseFoundation.Mosquitto y Git/OpenSSL."
}
function Mosquitto() {
  return Find-Tool 'mosquitto.exe' @(
    (Join-Path $env:ProgramFiles 'mosquitto\mosquitto.exe'),
    (Join-Path ([Environment]::GetFolderPath('ProgramFilesX86')) 'mosquitto\mosquitto.exe')
  )
}
function MosquittoPasswd() {
  return Find-Tool 'mosquitto_passwd.exe' @(
    (Join-Path $env:ProgramFiles 'mosquitto\mosquitto_passwd.exe'),
    (Join-Path ([Environment]::GetFolderPath('ProgramFilesX86')) 'mosquitto\mosquitto_passwd.exe')
  )
}
function OpenSsl() {
  return Find-Tool 'openssl.exe' @(
    (Join-Path $env:ProgramFiles 'Git\usr\bin\openssl.exe'),
    (Join-Path $env:ProgramFiles 'Git\mingw64\bin\openssl.exe'),
    (Join-Path ([Environment]::GetFolderPath('ProgramFilesX86')) 'Git\usr\bin\openssl.exe')
  )
}
function Check-Exit([string]$stage) {
  if($LASTEXITCODE -ne 0) { throw "$stage falló (código $LASTEXITCODE)" }
}
function Random-Password() {
  $bytes=New-Object byte[] 24
  $rng=[System.Security.Cryptography.RandomNumberGenerator]::Create()
  try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
  return [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+','-').Replace('/','_')
}
function Current-Broker() {
  if(-not (Test-Path $pidPath)) { return $null }
  try {
    $n=[int]((Get-Content -Raw $pidPath).Trim())
    $p=Get-Process -Id $n -ErrorAction SilentlyContinue
    if($p -and $p.ProcessName -eq 'mosquitto') { return $p }
  } catch { return $null }
  return $null
}
function Generate-Certs() {
  $openssl=OpenSsl
  New-Item -ItemType Directory -Path $certs -Force | Out-Null
  $ca=Join-Path $certs 'ca.crt'
  $caKey=Join-Path $certs 'ca.key'
  $key=Join-Path $certs 'server.key'
  $csr=Join-Path $certs 'server.csr'
  $crt=Join-Path $certs 'server.crt'
  $ext=Join-Path $certs 'server.ext'
  if((Test-Path $ca) -and (Test-Path $caKey) -and (Test-Path $crt)) { return }

  # OpenSSL prints key generation progress to stderr even on success.
  # Capture native stderr without turning progress into a PowerShell 5.1
  # NativeCommandError; still fail on a nonzero process exit code.
  function Invoke-OpenSsl([string[]]$arguments,[string]$stage) {
    $stdout=Join-Path $certs 'openssl-stdout.tmp'
    $stderr=Join-Path $certs 'openssl-stderr.tmp'
    $argsLine=($arguments | ForEach-Object {
      if($_ -match '[\s"]') { '"' + $_.Replace('"','\"') + '"' }
      else { $_ }
    }) -join ' '
    try {
      $process=Start-Process -FilePath $openssl -ArgumentList $argsLine -NoNewWindow -Wait -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
      if($process.ExitCode -ne 0) {
        $details=if(Test-Path $stderr) {
          (Get-Content -Tail 8 -Path $stderr -ErrorAction SilentlyContinue) -join ' '
        } else { '' }
        throw "$stage falló (código $($process.ExitCode)). $details"
      }
    } finally {
      Remove-Item -Path $stdout,$stderr -Force -ErrorAction SilentlyContinue
    }
  }

  Invoke-OpenSsl @(
    'req','-x509','-newkey','rsa:2048','-nodes','-sha256','-days','30',
    '-keyout',$caKey,'-out',$ca,'-subj','/CN=Comunidad-Conectada-Local-Test-CA',
    '-addext','basicConstraints=critical,CA:TRUE',
    '-addext','keyUsage=critical,keyCertSign,cRLSign'
  ) 'Crear CA local'
  Invoke-OpenSsl @(
    'req','-new','-newkey','rsa:2048','-nodes','-keyout',$key,
    '-out',$csr,'-subj','/CN=10.0.2.2'
  ) 'Crear certificado de servidor'
  @(
    'subjectAltName=IP:10.0.2.2,IP:127.0.0.1,DNS:localhost',
    'extendedKeyUsage=serverAuth',
    'keyUsage=digitalSignature,keyEncipherment'
  ) | Set-Content -Encoding ascii -Path $ext
  Invoke-OpenSsl @(
    'x509','-req','-in',$csr,'-CA',$ca,'-CAkey',$caKey,
    '-CAcreateserial','-days','30','-sha256','-extfile',$ext,'-out',$crt
  ) 'Firmar certificado del broker'
}
function Ensure-Users([string[]]$names) {
  $passwordTool=MosquittoPasswd
  if(Test-Path $credentialsPath) {
    $credentials=Get-Content -Raw $credentialsPath | ConvertFrom-Json
  } else { $credentials=New-Object PSObject }
  foreach($name in $names) {
    if($credentials.PSObject.Properties[$name]) { continue }
    $secret=Random-Password
    $argsList=@('-b')
    if(-not (Test-Path $passwordsPath)) { $argsList+= '-c' }
    $argsList+=@($passwordsPath,$name,$secret)
    & $passwordTool @argsList
    Check-Exit "Crear identidad MQTT $name"
    $credentials | Add-Member -NotePropertyName $name -NotePropertyValue ([pscustomobject]@{
      username=$name; password=$secret
    })
  }
  $credentials | ConvertTo-Json -Depth 5 | Set-Content -Path $credentialsPath -Encoding utf8
  $user=[Security.Principal.WindowsIdentity]::GetCurrent().Name
  & icacls.exe $credentialsPath '/inheritance:r' '/grant:r' ($user + ':(R,W)') | Out-Null
}
function Write-BrokerConfig() {
  $acl=Join-Path $lab 'acl'
  @('pattern write comunidades/comunidad01/alertas/%u',
    'pattern read comunidades/comunidad01/alertas/+') | Set-Content -Encoding ascii -Path $acl
  $p=$passwordsPath.Replace('\','/')
  $a=$acl.Replace('\','/')
  $cert=(Join-Path $certs 'server.crt').Replace('\','/')
  $key=(Join-Path $certs 'server.key').Replace('\','/')
  @(
    'listener 8883 127.0.0.1',
    'allow_anonymous false',
    "password_file $p",
    "acl_file $a",
    "certfile $cert",
    "keyfile $key",
    'persistence false',
    'log_dest stdout'
  ) | Set-Content -Encoding ascii -Path $configPath
}
function Listening() {
  $socket=New-Object System.Net.Sockets.TcpClient
  try {
    $async=$socket.BeginConnect('127.0.0.1',8883,$null,$null)
    if(-not $async.AsyncWaitHandle.WaitOne(1800)) { return $false }
    $socket.EndConnect($async)
    return $true
  } catch { return $false }
  finally { $socket.Dispose() }
}
switch($Action) {
  'status' {
    if((Current-Broker) -and (Listening)) { Write-Host 'Broker Windows activo: ssl://10.0.2.2:8883' }
    else { Write-Host 'Broker Windows detenido' }
  }
  'stop' {
    $p=Current-Broker
    if($p) { Stop-Process -Id $p.Id -Force }
    Remove-Item $pidPath -ErrorAction SilentlyContinue
    Write-Host 'Broker Windows detenido'
  }
  'add-user' {
    New-Item -ItemType Directory -Path $lab -Force | Out-Null
    Ensure-Users @($Uid)
    if(Current-Broker) { Write-Warning 'Reinicia el broker con stop y start para recargar las identidades.' }
    Write-Host "UID agregado: $Uid"
  }
  'start' {
    if((Current-Broker) -and (Listening)) {
      Write-Host 'Broker ya activo: ssl://10.0.2.2:8883'
      break
    }
    $broker=Mosquitto
    New-Item -ItemType Directory -Path $lab -Force | Out-Null
    Generate-Certs
    Ensure-Users @('demo-neighbor','demo-admin')
    Write-BrokerConfig
    $arguments='-c "{0}" -v' -f $configPath
    $process=Start-Process -FilePath $broker -ArgumentList $arguments -WindowStyle Hidden -PassThru
    Set-Content -Encoding ascii -Path $pidPath -Value $process.Id
    Start-Sleep -Seconds 2
    if($process.HasExited -or -not (Listening)) {
      Remove-Item $pidPath -ErrorAction SilentlyContinue
      throw 'Mosquitto no inició. Comprueba que el puerto 8883 esté libre y que se puedan leer los certificados.'
    }
    Write-Host 'Broker MQTT local ACTIVO, sin Docker'
    Write-Host 'Dirección Android Emulator: ssl://10.0.2.2:8883'
    Write-Host "CA a instalar en el emulador: $(Join-Path $certs 'ca.crt')"
    Write-Host "Identidades y contraseñas locales: $credentialsPath"
  }
}
