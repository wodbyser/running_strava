<#
PrivacyTunnel.ps1
Een kleine, lokale helper voor een privé-Windows-laptop.

Belangrijk:
  - Een VPN (OpenVPN/WireGuard) kan het verkeer van de laptop tunnelen.
  - Een HTTP/SOCKS5-proxy werkt alleen in apps waarin je die proxy instelt.
    Dit script verandert browserinstellingen niet automatisch.
  - DNS- en WebRTC-lekken zijn niet volledig betrouwbaar vanuit PowerShell te
    bewijzen. Dit script controleert de lokale DNS-configuratie en geeft een
    duidelijke waarschuwing; doe de browsercontrole ook handmatig (zie README).

Gebruik:
  .\PrivacyTunnel.ps1 status
  .\PrivacyTunnel.ps1 connect
  .\PrivacyTunnel.ps1 disconnect

Pas uitsluitend het CONFIGURATION-blok hieronder aan. Het script verzamelt of
verstuurd geen VPN-wachtwoorden en logt geen bezochte websites.
#>

[CmdletBinding()]
param(
    [ValidateSet('connect', 'disconnect', 'status')]
    [string] $Action = 'status'
)

# --------------------------- CONFIGURATION -------------------------------
# Kies precies één modus: OpenVPN, WireGuard of Proxy.
$Mode = 'WireGuard'

# OpenVPN: installeer OpenVPN Community en gebruik een .ovpn-bestand van je
# VPN-provider. Gebruik geen willekeurige config van internet.
$OpenVpnExe = 'C:\Program Files\OpenVPN\bin\openvpn.exe'
$OpenVpnConfig = 'C:\Users\JOU\Downloads\vpn\client.ovpn'

# WireGuard: installeer de officiële WireGuard Windows-client en gebruik een
# configuratiebestand dat je bij je provider hebt aangemaakt.
$WireGuardExe = 'C:\Program Files\WireGuard\wireguard.exe'
$WireGuardConfig = 'C:\Users\Gebruiker\AppData\Local\PrivacyTunnel\Wout-NL-FREE-128.conf'
# De tunnelnaam leidt het script af uit de bestandsnaam van de .conf: Windows
# maakt de service "WireGuardTunnel$<bestandsnaam>". Leeg laten = automatisch.
$WireGuardTunnelName = ''

# Proxy: bijvoorbeeld http://proxy.example:8080 of socks5://proxy.example:1080.
# Laat leeg wanneer je een VPN gebruikt. Vul geen wachtwoord in dit bestand in
# als dit bestand met anderen gedeeld of gesynchroniseerd wordt.
$ProxyUrl = ''

# Bekende, eenvoudige IP-dienst. De dienst ziet het publieke IP van de route
# die voor de test wordt gebruikt. Er wordt geen accountinformatie verstuurd.
$IpCheckUrl = 'https://api.ipify.org?format=json'
# ------------------------- END CONFIGURATION -----------------------------

$ErrorActionPreference = 'Stop'
$StateDirectory = Join-Path $env:LOCALAPPDATA 'PrivacyTunnel'
$StateFile = Join-Path $StateDirectory 'state.json'
$OpenVpnPidFile = Join-Path $StateDirectory 'openvpn.pid'

if ($Mode -notin @('OpenVPN', 'WireGuard', 'Proxy')) {
    throw "Ongeldige Mode '$Mode'. Kies OpenVPN, WireGuard of Proxy."
}

if ($Mode -eq 'WireGuard' -and -not $WireGuardTunnelName) {
    $WireGuardTunnelName = [System.IO.Path]::GetFileNameWithoutExtension($WireGuardConfig)
}

function Write-Info([string] $Message) { Write-Host "[INFO] $Message" -ForegroundColor Cyan }
function Write-Ok([string] $Message) { Write-Host "[ OK ] $Message" -ForegroundColor Green }
function Write-Warn([string] $Message) { Write-Host "[WARN] $Message" -ForegroundColor Yellow }
function Write-Fail([string] $Message) { Write-Host "[FOUT] $Message" -ForegroundColor Red }

function Assert-File([string] $Path, [string] $Description) {
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw "$Description niet gevonden: $Path"
    }
}

# Het installeren/stoppen van een WireGuard-tunnelservice vraagt beheerder-
# rechten. Zonder deze check lijkt het starten te lukken terwijl er niets
# gebeurt, en pas status vertelt dat de tunnel niet actief is.
function Assert-Admin {
    $principal = New-Object Security.Principal.WindowsPrincipal(
        [Security.Principal.WindowsIdentity]::GetCurrent())
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Hiervoor zijn beheerderrechten nodig. Open PowerShell als administrator (rechtermuisknop > Als administrator uitvoeren) en voer het commando opnieuw uit.'
    }
}

function Assert-WireGuardConfig([string] $Path) {
    Assert-File $Path 'WireGuard-configuratie'
    $text = Get-Content -LiteralPath $Path -Raw
    if ($text -notmatch '\[Interface\]') {
        throw "Dit lijkt geen geldige WireGuard-configuratie (geen [Interface]-blok): $Path"
    }
    if ($text -notmatch '(?m)^\s*PrivateKey\s*=') {
        throw "De configuratie bevat geen PrivateKey-regel: $Path"
    }
    if ($text -notmatch '(?m)^\s*AllowedIPs\s*=.*0\.0\.0\.0/0') {
        Write-Warn 'AllowedIPs bevat geen 0.0.0.0/0: niet al het verkeer gaat door de tunnel.'
    }
}

function Get-PublicIp([string] $Proxy = '') {
    for ($attempt = 1; $attempt -le 2; $attempt++) {
        try {
            $params = @{ Uri = $IpCheckUrl; UseBasicParsing = $true; TimeoutSec = 30 }
            if ($Proxy) { $params.Proxy = $Proxy }
            $response = Invoke-RestMethod @params
            if ($response.ip) { return [string]$response.ip }
            return [string]$response
        } catch {
            if ($attempt -ge 2) {
                Write-Warn "Publiek IP kon niet worden opgehaald: $($_.Exception.Message)"
                return $null
            }
            # Een tunnel die net start heeft even nodig voor de eerste handshake.
            Start-Sleep -Seconds 3
        }
    }
}

function Get-ActiveAdapters {
    Get-NetAdapter -Physical -ErrorAction SilentlyContinue |
        Where-Object Status -eq 'Up'
}

# Herkent een echte tunneladapter. Bewust op InterfaceDescription, want de naam
# van een WireGuard-tunnel kiest de gebruiker zelf (bijv. "Wout-NL-FREE-226").
# Tailscale staat er niet in: dat is alleen een volledige tunnel met een exit-node.
function Test-VpnAdapter($Adapter) {
    if (-not $Adapter) { return $false }
    if ($Adapter.InterfaceDescription -match 'WireGuard|TAP-Windows|OpenVPN|Wintun WFP') { return $true }
    if ($Adapter.Name -match 'WireGuard|TAP|OpenVPN|Wintun|VPN|Mullvad|Nord|Proton') { return $true }
    return $false
}

function Get-DefaultRoutes {
    Get-NetRoute -DestinationPrefix '0.0.0.0/0' -AddressFamily IPv4 -ErrorAction SilentlyContinue |
        Sort-Object RouteMetric, InterfaceMetric
}

function Get-DnsAssessment {
    $adapters = Get-NetAdapter -ErrorAction SilentlyContinue | Where-Object Status -eq 'Up'
    $rows = foreach ($adapter in $adapters) {
        $servers = @(Get-DnsClientServerAddress -InterfaceIndex $adapter.ifIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue |
            Select-Object -ExpandProperty ServerAddresses |
            Where-Object { $_ -and $_ -notlike '127.*' } | Select-Object -Unique)
        [pscustomobject]@{
            Name  = $adapter.Name
            IsVpn = Test-VpnAdapter $adapter
            Dns   = $servers
        }
    }
    $rows = @($rows)

    if ($Mode -eq 'Proxy') {
        return "Niet door een proxy te bepalen; controleer DNS in de browser."
    }

    $vpnRows = @($rows | Where-Object IsVpn)
    $allDns = @($rows | ForEach-Object { $_.Dns } | Select-Object -Unique)

    if ($vpnRows.Count -eq 0) {
        return "MOGELIJK DNS-LEK: geen herkenbare VPN-adapter actief; DNS: $($allDns -join ', ')"
    }

    $vpnDns = @($vpnRows | ForEach-Object { $_.Dns } | Select-Object -Unique)
    $otherRows = @($rows | Where-Object { -not $_.IsVpn -and $_.Dns.Count -gt 0 })
    $otherDns = @($otherRows | ForEach-Object { $_.Dns } | Where-Object { $vpnDns -notcontains $_ } | Select-Object -Unique)

    if ($otherDns.Count -eq 0) {
        return "VPN-DNS: $($vpnDns -join ', ') (geen andere DNS ingesteld)"
    }

    $otherNames = ($otherRows | ForEach-Object { $_.Name }) -join ', '
    return "VPN-DNS: $($vpnDns -join ', ') | LET OP: $otherNames heeft ook nog DNS ($($otherDns -join ', ')); " +
        'Windows kan die naast de tunnel gebruiken. Controleer op dnsleaktest.com (Extended test).'
}

function Show-Status {
    Write-Host "`nPrivacyTunnel status ($Mode)" -ForegroundColor White
    $ip = if ($Mode -eq 'Proxy' -and $ProxyUrl) { Get-PublicIp $ProxyUrl } else { Get-PublicIp }
    if ($ip) { Write-Host "Publiek IP nu:       $ip" }

    if (Test-Path $StateFile) {
        $state = Get-Content $StateFile -Raw | ConvertFrom-Json
        if ($state.BeforeIp) { Write-Host "IP vóór verbinden:  $($state.BeforeIp)" }
        if ($state.BeforeIp -and $ip -and $state.BeforeIp -ne $ip) { Write-Ok 'Publiek IP is gewijzigd.' }
        elseif ($state.BeforeIp -and $ip) { Write-Warn 'Publiek IP is niet gewijzigd.' }
    }

    if ($Mode -eq 'OpenVPN') {
        $running = $false
        if (Test-Path $OpenVpnPidFile) {
            $openVpnPid = [int](Get-Content $OpenVpnPidFile -Raw)
            $running = [bool](Get-Process -Id $openVpnPid -ErrorAction SilentlyContinue)
        }
        if ($running) { Write-Ok "OpenVPN-proces draait (PID $openVpnPid)." } else { Write-Warn 'OpenVPN-proces draait niet.' }
    } elseif ($Mode -eq 'WireGuard') {
        $service = Get-Service -Name "WireGuardTunnel`$$WireGuardTunnelName" -ErrorAction SilentlyContinue
        if ($service -and $service.Status -eq 'Running') { Write-Ok "WireGuard-tunnel is actief ($WireGuardTunnelName)." }
        else { Write-Warn 'WireGuard-tunnel is niet actief.' }
    } else {
        if ($ProxyUrl) { Write-Info "Proxy voor IP-check gebruikt: $ProxyUrl" }
        else { Write-Warn 'ProxyUrl is leeg.' }
    }

    $routes = Get-DefaultRoutes
    if ($routes) {
        $routeAdapter = Get-NetAdapter -InterfaceIndex $routes[0].ifIndex -ErrorAction SilentlyContinue
        Write-Host "Standaardroute:      interface $($routes[0].ifIndex) ($($routeAdapter.Name)), metric $($routes[0].RouteMetric)"
        if ($Mode -in @('OpenVPN', 'WireGuard') -and -not (Test-VpnAdapter $routeAdapter)) {
            Write-Warn 'De goedkoopste standaardroute lijkt geen VPN-interface; tunnelrouting is niet bevestigd.'
        } elseif ($Mode -in @('OpenVPN', 'WireGuard')) {
            Write-Ok 'De standaardroute wijst naar een herkenbare VPN-interface.'
        }
    }
    Write-Host "DNS-beoordeling:     $(Get-DnsAssessment)"
    Write-Host "WebRTC-lek:          niet vanuit PowerShell te bewijzen; browsercheck vereist"
    Write-Host ""
}

function Connect-Tunnel {
    # Eerst controleren, pas daarna state wegschrijven: bij een ontbrekend of
    # ongeldig bestand mag er geen verkeerd "IP van voor het verbinden" blijven staan.
    switch ($Mode) {
        'OpenVPN' {
            Assert-File $OpenVpnExe 'OpenVPN-programma'
            Assert-File $OpenVpnConfig 'OpenVPN-configuratie'
        }
        'WireGuard' {
            Assert-File $WireGuardExe 'WireGuard-programma'
            Assert-WireGuardConfig $WireGuardConfig
        }
        'Proxy' {
            if (-not $ProxyUrl) { throw 'Vul ProxyUrl in het configuratieblok in.' }
            if ($ProxyUrl -notmatch '^(https?|socks5)://') { throw 'ProxyUrl moet met http://, https:// of socks5:// beginnen.' }
        }
    }

    New-Item -ItemType Directory -Path $StateDirectory -Force | Out-Null
    $wasActive = $false
    if ($Mode -eq 'WireGuard') {
        $svc = Get-Service -Name "WireGuardTunnel`$$WireGuardTunnelName" -ErrorAction SilentlyContinue
        $wasActive = [bool]($svc -and $svc.Status -eq 'Running')
    }
    # Stond de tunnel al aan, dan is het huidige IP al het tunnel-IP. Bewaar dan
    # het eerder opgeslagen IP, anders vergelijkt status straks twee keer hetzelfde.
    $beforeIp = $null
    if ($wasActive -and (Test-Path $StateFile)) {
        $beforeIp = (Get-Content $StateFile -Raw | ConvertFrom-Json).BeforeIp
    }
    if (-not $beforeIp) {
        $beforeIp = if ($Mode -eq 'Proxy' -and $ProxyUrl) { Get-PublicIp $ProxyUrl } else { Get-PublicIp }
    }
    @{ BeforeIp = $beforeIp; ConnectedAt = (Get-Date).ToString('o') } |
        ConvertTo-Json | Set-Content -LiteralPath $StateFile -Encoding UTF8

    switch ($Mode) {
        'OpenVPN' {
            $process = Start-Process -FilePath $OpenVpnExe -ArgumentList @('--config', "`"$OpenVpnConfig`"") -PassThru
            $process.Id | Set-Content -LiteralPath $OpenVpnPidFile
            Write-Info 'OpenVPN gestart. Wacht enkele seconden en voer daarna status uit.'
        }
        'WireGuard' {
            $existing = Get-Service -Name "WireGuardTunnel`$$WireGuardTunnelName" -ErrorAction SilentlyContinue
            if ($existing -and $existing.Status -eq 'Running') {
                Write-Ok "WireGuard-tunnel '$WireGuardTunnelName' draait al; niets te doen."
            } elseif ($existing) {
                Assert-Admin
                Write-Info 'WireGuard-tunnel bestaat maar staat uit; wordt gestart (kan om beheerderstoestemming vragen).'
                Start-Service -Name "WireGuardTunnel`$$WireGuardTunnelName"
            } else {
                Assert-Admin
                Write-Info 'WireGuard wordt gestart. Windows kan om beheerderstoestemming vragen.'
                Start-Process -FilePath $WireGuardExe -ArgumentList @('/installtunnelservice', "`"$WireGuardConfig`"") -Wait
                if (-not (Get-Service -Name "WireGuardTunnel`$$WireGuardTunnelName" -ErrorAction SilentlyContinue)) {
                    throw "De tunnelservice 'WireGuardTunnel`$$WireGuardTunnelName' is niet aangemaakt. Controleer of WireGuard is geinstalleerd en of de configuratie geldig is."
                }
                Write-Info 'Wacht enkele seconden en voer daarna status uit.'
            }
        }
        'Proxy' {
            $null = Get-PublicIp $ProxyUrl
            Write-Ok 'Proxy bereikt voor de IP-check. Stel dezelfde proxy ook in je browser in.'
        }
    }
}

function Disconnect-Tunnel {
    switch ($Mode) {
        'OpenVPN' {
            if (Test-Path $OpenVpnPidFile) {
                $openVpnPid = [int](Get-Content $OpenVpnPidFile -Raw)
                Stop-Process -Id $openVpnPid -ErrorAction SilentlyContinue
                Remove-Item $OpenVpnPidFile -Force -ErrorAction SilentlyContinue
                Write-Ok 'OpenVPN-proces gestopt.'
            } else { Write-Warn 'Geen OpenVPN-PID gevonden.' }
        }
        'WireGuard' {
            Assert-File $WireGuardExe 'WireGuard-programma'
            if (-not (Get-Service -Name "WireGuardTunnel`$$WireGuardTunnelName" -ErrorAction SilentlyContinue)) {
                Write-Warn "Tunnel '$WireGuardTunnelName' is niet geinstalleerd; niets te stoppen."
                return
            }
            Assert-Admin
            Start-Process -FilePath $WireGuardExe -ArgumentList @('/uninstalltunnelservice', $WireGuardTunnelName) -Wait
            Write-Ok 'WireGuard-tunnel gestopt.'
        }
        'Proxy' { Write-Info 'Het script heeft geen browserinstelling gewijzigd; zet de proxy handmatig uit in je browser.' }
    }
}

try {
    switch ($Action) {
        'connect' { Connect-Tunnel; Show-Status }
        'disconnect' { Disconnect-Tunnel; Show-Status }
        'status' { Show-Status }
    }
} catch {
    Write-Fail $_.Exception.Message
    exit 1
}
