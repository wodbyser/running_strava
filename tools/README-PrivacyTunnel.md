# PrivacyTunnel voor Windows

Dit gratis PowerShell-hulpscript (`PrivacyTunnel.ps1`) is bedoeld voor de privé-laptop. Het start een bestaande
VPN-tunnel en controleert of het openbare IP verandert. Het script is geen VPN-provider en bevat geen gratis
VPN-dienst: je hebt een eigen tunnelconfiguratie nodig.

## Deze laptop: al ingesteld

| Instelling | Waarde |
|---|---|
| Modus | `WireGuard` |
| WireGuard-programma | `C:\Program Files\WireGuard\wireguard.exe` (officieel, ondertekend door WireGuard LLC) |
| Tunnelconfiguratie | `C:\Users\Gebruiker\AppData\Local\PrivacyTunnel\Wout-NL-FREE-226.conf` (Proton VPN, gratis) |
| Tunnelnaam | `Wout-NL-FREE-226` — wordt automatisch uit de bestandsnaam van de `.conf` afgeleid |

Gemeten resultaat op deze laptop: IP vóór verbinden `94.109.57.187`, via de tunnel `190.2.152.238`
(Proton-netwerk), standaardroute via de WireGuard-adapter, DNS via `10.2.0.1` van de tunnel.

## Gebruiken

Open PowerShell en ga naar de map van het script:

```powershell
cd C:\Users\Gebruiker\running\tools
.\PrivacyTunnel.ps1 status       # controleer of de tunnel aan staat en of je IP klopt
.\PrivacyTunnel.ps1 connect      # tunnel aan (vraagt eenmalig om beheerderstoestemming)
.\PrivacyTunnel.ps1 disconnect   # tunnel uit (vraagt ook om beheerderstoestemming)
```

`connect` is veilig om te herhalen: als de tunnel al draait, doet het script niets en blijft het
oorspronkelijke IP van vóór het verbinden bewaard voor de vergelijking.

De uitvoeringsbeleid-instelling staat al goed (`CurrentUser = RemoteSigned`), dus je hoeft niets aan te passen.
Werkt het script niet omdat PowerShell het blokkeert, dan helpt:

```powershell
Unblock-File .\PrivacyTunnel.ps1
```

## OpenCode per tunnel, killswitch en DNS-fix

```powershell
.\PrivacyTunnel.ps1 connect          # als administrator: tunnel + killswitch + DNS-fix
.\PrivacyTunnel.ps1 opencode         # OpenCode met eigen data voor deze tunnel
.\PrivacyTunnel.ps1 opencode run "vraag"   # argumenten gaan ongewijzigd naar OpenCode
.\PrivacyTunnel.ps1 disconnect       # alles weer terug
.\PrivacyTunnel.ps1 unlock           # noodknop als je geen internet meer hebt
```

- **OpenCode:** `opencode` start `opencode --standalone` met `XDG_DATA_HOME`, `XDG_CONFIG_HOME`, `XDG_STATE_HOME` en
  `XDG_CACHE_HOME` onder `%LOCALAPPDATA%\PrivacyTunnel\identities\<tunnelnaam>\`. Een andere `.conf` = andere
  map = geen logins, sessies of lokale ID's van de vorige tunnel. `--standalone` is nodig omdat de gedeelde
  OpenCode-achtergrondservice met de standaardmappen draait. De actie weigert te starten zonder actieve tunnel
  (`-AllowWithoutTunnel` omzeilt dat). Je moet per identiteit opnieuw inloggen; dezelfde provideraccount blijft
  herkenbaar. Config uit `~\.config\opencode` wordt alleen gekopieerd met `$OpenCodeSeedConfig = $true`.
- **Killswitch:** de Windows Firewall zet uitgaand verkeer op "blokkeren" en laat alleen de handshake naar het
  tunnel-eindpunt, DHCP en verkeer over de tunneladapter toe. Het LAN (printer, NAS) is dan ook dicht. Valt de
  tunnel weg, dan is er geen internet in plaats van een lek. De oude firewallinstelling komt bij `disconnect` terug.
- **DNS-fix:** de fysieke adapters (Wi-Fi/Ethernet) krijgen het DNS uit de `.conf`; de oude instelling (DHCP of
  vast) komt bij `disconnect` terug.
- Beide schakel je uit met `$EnableKillSwitch` / `$EnableDnsFix` in het configuratieblok. Alleen voor WireGuard.
- Beheerderrechten zijn nodig. Bij een mislukte `connect` draait het script killswitch en DNS-fix zelf terug.

## Wat het script controleert

- **IP vóór/na:** het script bewaart het IP van vóór `connect` lokaal en vergelijkt dat met het huidige IP.
- **Tunnel:** de Windows-service `WireGuardTunnel$<tunnelnaam>` moet `Running` zijn.
- **Route:** de goedkoopste standaardroute (`0.0.0.0/0`) moet naar de tunneladapter wijzen. Herkenning gaat op
  het type adapter, niet op de naam, zodat een zelfgekozen tunnelnaam geen valse waarschuwing geeft.
- **DNS:** het script laat zien welke DNS-servers per adapter zijn ingesteld.
- **WebRTC:** kan PowerShell niet betrouwbaar testen; daarvoor is een browsercheck nodig.

## Let op: DNS-lek

De VPN zet DNS `10.2.0.1` op de tunneladapter, maar je Wi-Fi adapter houdt zijn eigen DNS (bijvoorbeeld
`172.20.10.1` van een hotspot). Windows kan die naast de tunnel gebruiken, dus een DNS-lek is niet uitgesloten.
Controleer na het verbinden in de browser:

- <https://www.dnsleaktest.com/> (Extended test) — je hoort alleen DNS-servers van Proton te zien;
- een WebRTC-lekpagina — die hoort niet je echte IP te tonen.

Wil je dit gegarandeerd dicht hebben, gebruik dan de officiële Proton VPN-app met kill switch en
DNS-lekbescherming. Een losse WireGuard-`.conf` heeft geen kill switch: tijdens verbinden en verbreken kan
verkeer heel kort buiten de tunnel lopen.

## Andere Proton-server kiezen

1. Log in op protonvpn.com en download een nieuwe WireGuard-configuratie (`.conf`).
2. Zet het bestand in `C:\Users\Gebruiker\AppData\Local\PrivacyTunnel\`.
3. Pas in `PrivacyTunnel.ps1` alleen `$WireGuardConfig` aan naar het nieuwe pad.
   De tunnelnaam volgt automatisch de bestandsnaam, dus `$WireGuardTunnelName` leeg laten is goed.
4. `.\PrivacyTunnel.ps1 connect` en daarna `status`.

Verwijder de oude tunnel eerst in de WireGuard-app als je niet twee tunnels naast elkaar wilt.

## Bestanden

- `PrivacyTunnel.ps1` — het script (configuratieblok bovenaan).
- `%LOCALAPPDATA%\PrivacyTunnel\state.json` — het laatst bewaarde IP van vóór het verbinden.
- De `.conf` met je privésleutel staat bewust buiten deze git-repo. Deel of commit die nooit.

## Veiligheid

- Het script wijzigt geen router of browserprofiel en installeert niets. Het wijzigt wel (met `connect`, alleen
  voor WireGuard) de Windows Firewall-standaard voor uitgaand verkeer en het DNS van de fysieke adapters, en
  draait dat bij `disconnect` of `unlock` terug.
- Gebruik uitsluitend configuraties van je eigen VPN-provider; nooit een willekeurige `.conf` van internet.
- Een VPN beschermt niet tegen phishing, malware, browserfingerprinting of tracking via ingelogde accounts.
