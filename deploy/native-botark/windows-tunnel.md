# Windows native host tunnel

## Optional SSH transit host

Use a transit host when Windows needs a separate SSH hop to reach the relay. The Windows SSH connection forwards its native API to loopback port `19474` on the transit host. A second SSH connection forwards relay loopback port `19475` to that transit port. The Windows API credential stays on Windows and the relay. The transit host needs the dedicated public SSH key.

In the PowerShell example, replace the SSH host and port with values already verified in `known_hosts`. Provisioning requires root access to create the restricted SSH account and install its server configuration. Add `-i` to the provisioning `ssh` and `scp` commands if you use a separate administrative identity. The Windows supervisor uses its own restricted transit key.

```powershell
$transitHost = 'transit.example.com'
$transitPort = 22
$transitAdmin = 'root@transit.example.com'
.\deploy\native-botark\windows-tunnel.ps1 -Action prepare -Transit -RelayHost $transitHost -RelayPort $transitPort
$nativeDir = Join-Path $env:LOCALAPPDATA 'AIAnywhere\BotArkNative'
$setup = '/run/aianywhere-windows-transit-setup.sh'
scp -P $transitPort -o StrictHostKeyChecking=yes .\deploy\native-botark\windows-tunnel-relay.sh "${transitAdmin}:$setup"
if ($LASTEXITCODE -ne 0) { throw 'Transit setup upload failed' }
Get-Content -LiteralPath (Join-Path $nativeDir 'windows-tunnel-transit-ed25519.pub') |
    ssh -p $transitPort -T -o StrictHostKeyChecking=yes $transitAdmin "tr -d '\r' | bash $setup --transit"
if ($LASTEXITCODE -ne 0) { throw 'Transit SSH setup failed' }
.\deploy\native-botark\windows-tunnel.ps1 -Action register -Transit
```

New installs use the **AI Anywhere Windows BotArk Tunnel (Transit)** shortcut to start the supervisor at Windows logon. An existing shortcut for the same supervisor is reused. The supervisor retries 15 seconds after SSH exits. Both SSH peers detect lost sessions using 20-second keepalives. Configure and verify the [relay-to-transit connection](tunnel.md#route-windows-through-the-botark-host) before switching the relay. If you are replacing a direct tunnel, run `.\deploy\native-botark\windows-tunnel.ps1 -Action disable` after the switch. This stops the direct supervisor and removes its startup shortcut. Run the direct `register` command to reuse its key and configuration.

## Direct connection to the relay

The native Windows BotArk build listens on `127.0.0.1:19473` and reads its API token from `%LOCALAPPDATA%\AIAnywhere\BotArkNative\host.token` by default. The launcher can override this path with `BOTARK_NATIVE_TOKEN_FILE`. A separate SSH process forwards the relay's `127.0.0.1:19474` to that Windows port. The cloud BotArk installation can continue using the relay's `127.0.0.1:19473`. [Build and install the native Windows version](windows.md)

## Provision

Run these commands in PowerShell from the repository root. Replace `root@relay.example.com` with your administrative SSH destination. The destination hostname and port must already have a verified entry in Windows OpenSSH's `known_hosts`.

```powershell
$relay = 'root@relay.example.com'
$sshConfig = ssh -G $relay 2>$null
$server = (($sshConfig | Where-Object { $_ -match '^hostname ' }) -split ' ',2)[1]
$port = [int](($sshConfig | Where-Object { $_ -match '^port ' }) -split ' ',2)[1]
.\deploy\native-botark\windows-tunnel.ps1 -Action prepare -RelayHost $server -RelayPort $port
$nativeDir = Join-Path $env:LOCALAPPDATA 'AIAnywhere\BotArkNative'
$setup = '/run/aianywhere-windows-native-tunnel-setup.sh'
scp -o BatchMode=yes -o StrictHostKeyChecking=yes .\deploy\native-botark\windows-tunnel-relay.sh "${relay}:$setup"
if ($LASTEXITCODE -ne 0) { throw 'Setup upload failed' }
$publicKey = [IO.File]::ReadAllText((Join-Path $nativeDir 'windows-tunnel-ed25519.pub')).Trim()
$apiCredential = [IO.File]::ReadAllText((Join-Path $nativeDir 'host.token')).Trim()
try {
    @($publicKey,$apiCredential) | ssh -T -o BatchMode=yes -o StrictHostKeyChecking=yes $relay "tr -d '\r' | bash $setup"
    if ($LASTEXITCODE -ne 0) { throw 'Relay setup failed' }
} finally { Remove-Variable apiCredential }
.\deploy\native-botark\windows-tunnel.ps1 -Action register
```

The relay's SSH daemon restricts `aianywhere-botark-windows` to remote forwarding on `127.0.0.1:19474`. The account has no shell sessions, local forwards or public listeners. On Windows, the supervisor fixes the forwarding destination at `127.0.0.1:19473` and uses a dedicated SSH key. Its current-user Startup folder shortcut starts it at logon, and the process reconnects after network interruptions. The API credential is stored in `%LOCALAPPDATA%\AIAnywhere\BotArkNative\host.token` on Windows and `/etc/aianywhere-botark-relay/windows-token` on the relay. Pass only the filename to the launch configuration.

## Verify and stop

The Windows client and its dedicated server-side SSH session both send keepalives after 20 seconds of silence. Three unanswered keepalives cause the disconnected session to release its listening port so the Windows supervisor can reconnect.

On the relay, check the bound address and query the Windows assistant catalog:

```sh
ss -ltn '( sport = :19474 )'
{ printf 'Authorization: Bearer '; cat /etc/aianywhere-botark-relay/windows-token; } |
  curl --fail --silent --show-error --max-time 20 -H @- http://127.0.0.1:19474/v1/assistants
```

To disable logon startup, open `shell:startup` and remove the shortcut named **AI Anywhere Windows BotArk Tunnel**. Signing out stops the current tunnel. Run the register step again to reconnect and restore the shortcut. If Windows signs out or shuts down, this desktop endpoint goes offline.
