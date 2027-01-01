# Self-hosting guide (1.0)

The commands below use Windows PowerShell and assume you're starting from the project root.

## 1. Deploy the relay

Enable Workers in Cloudflare and choose a Worker name, such as `my-big-fat-dragon`.

```powershell
Push-Location relay
npm.cmd ci
npx.cmd wrangler login
npx.cmd wrangler deploy --name my-big-fat-dragon
Pop-Location
```

Note the HTTPS URL reported after deployment.

## 2. Generate a signing key and install the registration APK

```powershell
New-Item -ItemType Directory -Force .private | Out-Null
keytool -genkeypair -storetype JKS -keystore .private/bridge.jks -alias bridge -keyalg RSA -keysize 2048 -validity 10000
$env:BRIDGE_SIGN_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host 'Signing password' -AsSecureString)).Password
$env:BRIDGE_DEFAULT_ORIGIN = Read-Host 'Worker HTTPS URL'
$env:BRIDGE_DEFAULT_ORIGIN | Set-Content .private/url.txt -Encoding ascii
.\android\gradlew.bat -p android :app:assembleRelease
```

When creating the signing key, use the same password for the key and the keystore. Install `android/app/build/outputs/apk/release/app-release.apk` and copy the DF1 device fingerprint from the app's connection settings. Reuse the same signing key and relay URL for subsequent builds; installing updates over the existing app preserves the device registration.

## 3. Finish binding and install the release

```powershell
$fingerprint = Read-Host 'DF1 device fingerprint'
$fingerprint | Set-Content .private/bound-device.txt -Encoding ascii
python tools/prepare_controller.py .private
Push-Location relay
$fingerprint | npx.cmd wrangler secret put DEVICE_KEY --name my-big-fat-dragon
Pop-Location
.\android\gradlew.bat -p android :app:assembleRelease :practice:assembleRelease
```

Install the new `app-release.apk` over the previous version, enable assistance, and grant the permissions shown by Android.

## 4. Connect and use

```powershell
$env:BRIDGE_SESSION = (Resolve-Path .private/controller.session).Path
python cloud/bridge.py status
python cloud/bridge.py screen
python cloud/bridge.py mcp
```

To monitor pet interaction logs in real time, run `python cloud/pet_watch.py` separately.

To make the APKs available for download from the Worker:

```powershell
New-Item -ItemType Directory -Force dist | Out-Null
Copy-Item android/app/build/outputs/apk/release/app-release.apk dist/bridge.apk
Copy-Item android/practice/build/outputs/apk/release/practice-release.apk dist/practice.apk
Get-FileHash dist/bridge.apk, dist/practice.apk -Algorithm SHA256 | ForEach-Object {
    $_.Hash.ToLower() + '  ' + (Split-Path $_.Path -Leaf)
} | Set-Content dist/SHA256SUMS -Encoding ascii
.\tools\StageApk.ps1
Push-Location relay
npx.cmd wrangler deploy --name my-big-fat-dragon
Pop-Location
```

## Pet interaction logs
The log records the pet's pokes, pickups, deliberate throws, initial landings, bounces, opens, timestamps, and sequence numbers. Reported events are acknowledged only after the chat message is actually delivered. Events are stored on the phone and your own relay according to the protocol. This version does not regularly clear relay logs; manage the data according to your needs. I have no idea where all this data goes either. Ask your own AI; I'm too lazy to ask.

## Stop
Use Stop Assistance in the app's connection settings. You can revoke Accessibility, screen sharing, and file permissions in Android's system settings. Keep your signing key and configuration if you need to redeploy.

## License
When operating a modified AGPL version for others, provide a link to download the corresponding modified source code through the service.

---

# 自托管配置（1.0）

以下命令以 Windows PowerShell 为例，从项目根目录开始。

## 1. 部署中继

在 Cloudflare 开通 Workers，选择一个 Worker 名称，例如 `my-big-fat-dragon`。

```powershell
Push-Location relay
npm.cmd ci
npx.cmd wrangler login
npx.cmd wrangler deploy --name my-big-fat-dragon
Pop-Location
```

记下部署输出的 HTTPS 地址。

## 2. 生成签名并安装登记包

```powershell
New-Item -ItemType Directory -Force .private | Out-Null
keytool -genkeypair -storetype JKS -keystore .private/bridge.jks -alias bridge -keyalg RSA -keysize 2048 -validity 10000
$env:BRIDGE_SIGN_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host '签名口令' -AsSecureString)).Password
$env:BRIDGE_DEFAULT_ORIGIN = Read-Host 'Worker HTTPS 地址'
$env:BRIDGE_DEFAULT_ORIGIN | Set-Content .private/url.txt -Encoding ascii
.\android\gradlew.bat -p android :app:assembleRelease
```

创建签名时，密钥口令使用与密钥库相同的口令。安装 `android/app/build/outputs/apk/release/app-release.apk`，在应用连接设置中复制 DF1 设备指纹。后续沿用这份签名密钥与中继地址，覆盖安装即可保留登记。

## 3. 完成绑定和正式安装

```powershell
$fingerprint = Read-Host 'DF1 设备指纹'
$fingerprint | Set-Content .private/bound-device.txt -Encoding ascii
python tools/prepare_controller.py .private
Push-Location relay
$fingerprint | npx.cmd wrangler secret put DEVICE_KEY --name my-big-fat-dragon
Pop-Location
.\android\gradlew.bat -p android :app:assembleRelease :practice:assembleRelease
```

再次覆盖安装 `app-release.apk`，开启协助并按系统页面完成授权。

## 4. 连接并使用

```powershell
$env:BRIDGE_SESSION = (Resolve-Path .private/controller.session).Path
python cloud/bridge.py status
python cloud/bridge.py screen
python cloud/bridge.py mcp
```

桌宠实时日志可另行运行 `python cloud/pet_watch.py`。

如需让 Worker 提供 APK 下载：

```powershell
New-Item -ItemType Directory -Force dist | Out-Null
Copy-Item android/app/build/outputs/apk/release/app-release.apk dist/bridge.apk
Copy-Item android/practice/build/outputs/apk/release/practice-release.apk dist/practice.apk
Get-FileHash dist/bridge.apk, dist/practice.apk -Algorithm SHA256 | ForEach-Object {
    $_.Hash.ToLower() + '  ' + (Split-Path $_.Path -Leaf)
} | Set-Content dist/SHA256SUMS -Encoding ascii
.\tools\StageApk.ps1
Push-Location relay
npx.cmd wrangler deploy --name my-big-fat-dragon
Pop-Location
```

## 桌宠日志
日志记录桌宠自身的戳、拎起、主动抛掷、首次落地、回弹、打开以及时间/序号。只有聊天真正送达后才确认已报告的事件。事件在手机及自有中继按协议保存；此版本没有定期中继日志清理，按自己的使用需求管理数据。我也不知道这堆数据会被放到哪里，问你们自己的AI吧我懒得问。

## 停止
使用应用连接设置中的停止协助；系统设置可撤销无障碍、投屏及文件授权。需要重新部署时保留自己的签名密钥和配置。

## 许可证
对外运行修改后的 AGPL 版本时，通过服务提供修改后的对应源码下载链接。
