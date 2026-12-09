# PrivacyTunnel voor Windows

Dit gratis PowerShell-hulpscript (`PrivacyTunnel.ps1`) is bedoeld voor de privé-laptop. Het helpt op openbare wifi door een bestaande VPN-tunnel te starten en te controleren of het openbare IP verandert. Het script is geen VPN-provider en bevat geen gratis VPN-dienst.

## Installeren

1. Installeer op de privé-laptop één officiële client:
   - **OpenVPN Community** en een `.ovpn`-configuratie van je VPN-provider, of
   - **WireGuard** en een `.conf`-configuratie van je VPN-provider.
2. Kopieer `PrivacyTunnel.ps1` naar bijvoorbeeld `C:\Tools\PrivacyTunnel\`.
3. Open het bestand in Kladblok/VS Code en pas alleen het configuratieblok aan:
   - zet `$Mode` op `OpenVPN`, `WireGuard` of `Proxy`;
   - vul het volledige pad naar de client en je eigen config in;
   - vul bij een proxy `$ProxyUrl` in, bijvoorbeeld `http://host:8080` of `socks5://host:1080`.
4. Gebruik uitsluitend configbestanden van je eigen VPN-provider. Zet geen VPN-wachtwoord in dit script. Als OpenVPN om inloggegevens vraagt, gebruik de officiële client of de beveiligde credential-methode van de provider.

## Uitvoeren

Open PowerShell in de scriptmap:

```powershell
Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
.\PrivacyTunnel.ps1 status
.\PrivacyTunnel.ps1 connect
.\PrivacyTunnel.ps1 status
.\PrivacyTunnel.ps1 disconnect
```

OpenVPN of WireGuard kan zelf om beheerderstoestemming vragen voor het installeren van een netwerkadapter. Geef die toestemming alleen aan de officieel geïnstalleerde client; start PowerShell niet standaard als administrator.

## Proxy-modus

In proxy-modus gebruikt het script de proxy voor zijn eigen IP-check. Dat maakt niet automatisch alle browserverkeer proxy-verkeer. Stel dezelfde proxy daarom ook in de browser in (instellingen voor netwerk/proxy). Een SOCKS5-proxy wordt niet door elke browser of Windows-app ondersteund. Een proxy beschermt bovendien niet tegen DNS- of WebRTC-lekken zoals een goed geconfigureerde VPN dat kan doen.

## Status en lekcontroles

- **IP vóór/na:** het script bewaart lokaal het IP vóór `connect` en vergelijkt dit met het huidige IP.
- **Tunnel:** OpenVPN-proces, WireGuard-service en de standaardroute worden gecontroleerd.
- **DNS:** de scriptmelding is een lokale aanwijzing, geen absolute garantie. Controleer na verbinden ook in de browser via bijvoorbeeld `https://www.dnsleaktest.com/` (Extended test). Verwacht uitsluitend DNS-servers van de VPN-provider of de door de VPN ingestelde beveiligde DNS.
- **WebRTC:** PowerShell kan WebRTC niet betrouwbaar testen. Open in de browser een WebRTC-lekpagina, of controleer in Firefox de WebRTC-instellingen. Een WebRTC-pagina mag niet het echte publieke IP tonen.

Als het IP niet verandert, er geen tunneladapter verschijnt of een lek wordt gemeld: stop met browsen op die verbinding, verbreek de tunnel, controleer de providerconfiguratie en verbind opnieuw. Een VPN is geen garantie tegen phishing, malware, browserfingerprinting of tracking via ingelogde accounts; dit script doet uitsluitend IP-/tunnelprivacy.

## Belangrijke veiligheidskeuzes

- Het script wijzigt geen Windows-firewall, router, DNS-instellingen of browserprofiel.
- Het script installeert niets en maakt geen account aan.
- Gebruik bij voorkeur de **kill switch** van de officiële VPN-client. Dit losse script kan niet garanderen dat verkeer nooit kort buiten de tunnel om loopt tijdens verbinden of verbreken.
- Deel `.ovpn`-, `.conf`- en eventuele credentialbestanden nooit; daarin kunnen sleutels of privégegevens staan.
