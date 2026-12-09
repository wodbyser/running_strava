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
$Mode = 'OpenVPN'

# OpenVPN: installeer OpenVPN Community en gebruik een .ovpn-bestand van je
# VPN-provider. Gebruik geen willekeurige config van internet.
$OpenVpnExe = 'C:\Program Files\OpenVPN\bin\openvpn.exe'
$OpenVpnConfig = 'C:\Users\JOU\Downloads\vpn\client.ovpn'

# WireGuard: installeer de officiële WireGuard Windows-client en gebruik een
# configuratiebestand dat je bij je provider hebt aangemaakt.
$WireGuardExe = 'C:\Program Files\WireGuard\wireguard.exe'
$WireGuardConfig = 'C:\Users\JOU\Downloads\vpn\private-tunnel.conf'
$WireGuardTunnelName = 'private-tunnel'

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

function Write-Info([string] $Message) { Write-Host "[INFO] $Message" -ForegroundColor Cyan }
function Write-Ok([string] $Message) { Write-Host "[ OK ] $Message" -ForegroundColor Green }
function Write-Warn([string] $Message) { Write-Host "[WARN] $Message" -ForegroundColor Yellow }
function Write-Fail([string] $Message) { Write-Host "[FOUT] $Message" -ForegroundColor Red }

function Assert-File([string] $Path, [string] $Description) {
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw "$Description niet gevonden: $Path"
    }
}

function Get-PublicIp([string] $Proxy = '') {
    try {
        $params = @{ Uri = $IpCheckUrl; UseBasicParsing = $true; TimeoutSec = 15 }
        if ($Proxy) { $params.Proxy = $Proxy }
        $response = Invoke-RestMethod @params
        if ($response.ip) { return [string]$response.ip }
        return [string]$response
    } catch {
        Write-Warn "Publiek IP kon niet worden opgehaald: $($_.Exception.Message)"
        return $null
    }
}

function Get-ActiveAdapters {
    Get-NetAdapter -Physical -ErrorAction SilentlyContinue |
        Where-Object Status -eq 'Up'
}

function Get-DefaultRoutes {
    Get-NetRoute -DestinationPrefix '0.0.0.0/0' -AddressFamily IPv4 -ErrorAction SilentlyContinue |
        Sort-Object RouteMetric, InterfaceMetric
}

function Get-DnsAssessment {
    $adapters = Get-NetAdapter -ErrorAction SilentlyContinue | Where-Object Status -eq 'Up'
    $dns = foreach ($adapter in $adapters) {
        Get-DnsClientServerAddress -InterfaceIndex $adapter.ifIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue |
            Select-Object -ExpandProperty ServerAddresses
    }
    $dns = @($dns | Where-Object { $_ -and $_ -notlike '127.*' } | Select-Object -Unique)
    $vpnAdapter = $adapters | Where-Object {
        $_.Name -match 'WireGuard|TAP|OpenVPN|Wintun|VPN|Mullvad|Nord|Proton'
    }

    if ($Mode -eq 'Proxy') {
        return "Niet door een proxy te bepalen; controleer DNS in de browser. Lokale DNS: $($dns -join ', ')"
    }
    if ($vpnAdapter -and $dns.Count -gt 0) {
        return "Controleer handmatig: actieve VPN-adapter(s) gevonden ($($vpnAdapter.Name -join ', ')); DNS: $($dns -join ', ')"
    }
    return "MOGELIJK DNS-LEK: geen herkenbare VPN-adapter gevonden; DNS: $($dns -join ', ')"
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
        $service = Get-Service "WireGuardTunnel$WireGuardTunnelName" -ErrorAction SilentlyContinue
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
        if ($Mode -in @('OpenVPN', 'WireGuard') -and $routeAdapter.Name -notmatch 'WireGuard|TAP|OpenVPN|Wintun|VPN|Mullvad|Nord|Proton') {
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
    New-Item -ItemType Directory -Path $StateDirectory -Force | Out-Null
    $beforeIp = if ($Mode -eq 'Proxy' -and $ProxyUrl) { Get-PublicIp $ProxyUrl } else { Get-PublicIp }
    @{ BeforeIp = $beforeIp; ConnectedAt = (Get-Date).ToString('o') } |
        ConvertTo-Json | Set-Content -LiteralPath $StateFile -Encoding UTF8

    switch ($Mode) {
        'OpenVPN' {
            Assert-File $OpenVpnExe 'OpenVPN-programma'
            Assert-File $OpenVpnConfig 'OpenVPN-configuratie'
            $process = Start-Process -FilePath $OpenVpnExe -ArgumentList @('--config', "`"$OpenVpnConfig`"") -PassThru
            $process.Id | Set-Content -LiteralPath $OpenVpnPidFile
            Write-Info 'OpenVPN gestart. Wacht enkele seconden en voer daarna status uit.'
        }
        'WireGuard' {
            Assert-File $WireGuardExe 'WireGuard-programma'
            Assert-File $WireGuardConfig 'WireGuard-configuratie'
            Write-Info 'WireGuard wordt gestart. Windows kan om beheerderstoestemming vragen.'
            Start-Process -FilePath $WireGuardExe -ArgumentList @('/installtunnelservice', "`"$WireGuardConfig`"") -Wait
            Write-Info 'Wacht enkele seconden en voer daarna status uit.'
        }
        'Proxy' {
            if (-not $ProxyUrl) { throw 'Vul ProxyUrl in het configuratieblok in.' }
            if ($ProxyUrl -notmatch '^(https?|socks5)://') { throw 'ProxyUrl moet met http://, https:// of socks5:// beginnen.' }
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
