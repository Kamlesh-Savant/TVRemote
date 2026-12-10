# TV Remote

Android TV / Google TV (jaise Mi TV) ke liye halki remote app. Phone aur TV ek hi WiFi par hone chahiye.
Android 5.0+ par chalti hai. Koi extra library nahi hai, isliye APK bahut chhoti hai.

## Features
- D-pad, OK, Back, Home, Menu, Play/Pause, Power, Input, Settings
- Volume aur Channel (button dabaye rakhne par baar-baar chalta hai). Phone ke volume buttons se bhi TV ka volume badalta hai.
- Keyboard: phone par type karein, text TV ke search box mein jayega
- Voice: mic dabayein aur boliye. Text TV ke search box mein chala jayega. Mic ko **long-press** karke Hindi/English badal sakte hain.
- App shortcuts: YouTube, Netflix, Prime Video, Hotstar

## Ye kaise kaam karti hai
Yeh wahi **Android TV Remote protocol v2** use karti hai jo Google ka "Google TV" app use karta hai:
- TV dhoondhna: mDNS `_androidtvremote2._tcp`
- Pairing: port 6467 (TV par 6 akshar ka code aata hai)
- Remote: port 6466 (TLS + protobuf)

TV par Developer mode ya koi app install karne ki zaroorat nahi.

## Build (GitHub Actions)
1. GitHub par ek naya repo banayein aur yeh folder push karein:
   ```
   git init
   git add .
   git commit -m "TV Remote app"
   git branch -M main
   git remote add origin https://github.com/<aapka-username>/TVRemote.git
   git push -u origin main
   ```
2. Repo mein **Actions** tab kholein. "Build APK" workflow apne aap chalega (3-5 minute).
3. Workflow khatam hone par neeche **Artifacts** mein `TVRemote-apk` download karein. Zip ke andar APK hai.
4. Tag push karne par (jaise `git tag v1.0 && git push --tags`) APK **Releases** page par bhi aa jayegi. Wahan se phone par seedha download kar sakte hain.

### Signing key (recommended)
Signing key ke bina har build ek naye debug key se sign hoti hai. Tab nayi APK install karne se pehle purani uninstall karni padti hai, aur TV dobara pair karna padta hai. Isse bachne ke liye ek baar keystore bana kar GitHub Secrets mein daal dein:

```
keytool -genkeypair -v -keystore release.jks -alias tvremote -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 release.jks > release.jks.b64      # Windows PowerShell: [Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks")) > release.jks.b64
```
(`keytool` JDK ke saath aata hai.)

Repo → Settings → Secrets and variables → Actions mein yeh 4 secrets add karein:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | `release.jks.b64` file ka content |
| `KEYSTORE_PASSWORD` | keystore ka password |
| `KEY_ALIAS` | `tvremote` |
| `KEY_PASSWORD` | key ka password |

Iske baad workflow ek chhoti signed **release** APK (`app-release.apk`) bhi banayega. `release.jks` ko sambhaal kar rakhein aur repo mein commit na karein.

## Pehli baar use karna
1. APK install karein (phone par "Unknown sources" / "Install unknown apps" allow karna pad sakta hai).
2. App kholein. TV list mein dikhega. Na dikhe to **IP se jodein** dabayein (TV: Settings → Network → IP address).
3. TV par tap karein. TV screen par 6 akshar ka code aayega, use phone mein daalein.
4. Ho gaya. Agli baar app seedha remote kholegi.

## Code ka dhancha
```
app/src/main/java/com/tvremote/app/
├─ net/Proto.kt            protobuf wire format (chhota, hand-written)
├─ net/CertManager.kt      phone ka RSA key + self-signed certificate
├─ net/Tls.kt              TLS connection (client certificate ke saath)
├─ discovery/TvDiscovery.kt  WiFi par TV dhoondhna (NsdManager)
├─ pairing/PairingClient.kt  pairing (port 6467)
├─ remote/RemoteClient.kt    remote commands (port 6466)
└─ ui/                       DeviceListActivity, RemoteActivity
```
App shortcut links [RemoteActivity.kt](app/src/main/java/com/tvremote/app/ui/RemoteActivity.kt) ke `setupButtons()` mein hain. Kisi bhi installed app ke liye `market://launch?id=<package name>` use kar sakte hain.
