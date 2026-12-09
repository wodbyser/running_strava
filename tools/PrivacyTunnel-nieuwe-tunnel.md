# Nieuwe WireGuard-tunnel (Proton VPN) in PrivacyTunnel.ps1

Het script leidt de tunnelnaam af uit de bestandsnaam van de `.conf`.
Zet je een nieuwe `.conf` neer, dan hoef je alleen het pad in het script aan te passen.

Alle commando's hieronder voer je uit in **PowerShell als administrator**
(Start > typ `PowerShell` > rechtermuisknop > Als administrator uitvoeren).

## 1. Oude tunnel stoppen en verwijderen

Dit stopt de oude tunnelservice (doe dit met de oude `.conf` nog ingesteld in het script):

```powershell
cd C:\Users\Gebruiker\running\tools
.\PrivacyTunnel.ps1 disconnect
```

Staat de oude tunnel ook in de WireGuard-app: selecteer hem daar en klik op **Delete**.
Controle, dit moet leeg zijn:

```powershell
Get-Service 'WireGuardTunnel*'
```

## 2. Nieuwe .conf in de juiste map zetten

Download de `.conf` bij Proton (Downloads > WireGuard) en kopieer hem.
Pas de bestandsnaam hieronder aan naar die van jou (zonder spaties):

```powershell
$nieuw = 'Wout-NL-FREE-128.conf'
Copy-Item "$env:USERPROFILE\Downloads\$nieuw" "$env:LOCALAPPDATA\PrivacyTunnel\" -Force
```

Optioneel de oude `.conf` opruimen:

```powershell
Remove-Item "$env:LOCALAPPDATA\PrivacyTunnel\Wout-NL-FREE-226.conf"
```

## 3. Pad in het script aanpassen

Open het script:

```powershell
notepad C:\Users\Gebruiker\running\tools\PrivacyTunnel.ps1
```

Zoek `$WireGuardConfig` en zet de nieuwe bestandsnaam erin. Laat `$WireGuardTunnelName = ''` leeg.

```powershell
$WireGuardConfig = 'C:\Users\Gebruiker\AppData\Local\PrivacyTunnel\Wout-NL-FREE-128.conf'
```

## 4. Verbinden en controleren

```powershell
cd C:\Users\Gebruiker\running\tools
.\PrivacyTunnel.ps1 connect
.\PrivacyTunnel.ps1 status
```

Goed als je ziet:

- `[ OK ] Publiek IP is gewijzigd.`
- `[ OK ] WireGuard-tunnel is actief (<naam>).`
- `[ OK ] De standaardroute wijst naar een herkenbare VPN-interface.`

De waarschuwing over DNS op Wi-Fi is normaal. Check zo nodig op <https://dnsleaktest.com> (Extended test).

## Problemen

| Melding | Oplossing |
|---|---|
| `Hiervoor zijn beheerderrechten nodig` | PowerShell niet als administrator geopend: opnieuw openen als admin. |
| `WireGuard-configuratie niet gevonden` | Pad in `$WireGuardConfig` klopt niet met de bestandsnaam in de map. |
| `tunnelservice ... is niet aangemaakt` | WireGuard niet geinstalleerd of `.conf` ongeldig. |
| `Publiek IP is niet gewijzigd` | Tunnel draait niet of Proton-server is vol: download een andere `.conf` en begin bij stap 2. |

Tunnel uitzetten:

```powershell
.\PrivacyTunnel.ps1 disconnect
```
