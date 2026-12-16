# Personal Bark build

`personal/bark` builds `cn.ppps.forwarder.personal` alongside the upstream app. `fix/bark-encrypted-transport` contains the changes intended for upstream review. Keep device URLs, AES keys, APKs and signing material out of Git.

## Install and update

Use JDK 11, Android SDK 33 and Build Tools 33.0.1. Set `JAVA_HOME` and `ANDROID_HOME` for the local installation. On a new Mac, restore your existing signing identity first. Only create a new identity for a first install.

```sh
umask 077
keys="$HOME/.android/smsf-personal"
mkdir -m 700 "$keys" && (
  set -e
  openssl rand -hex 32 > "$keys/signing.pass"
  keytool -genkeypair -alias smsf -keyalg RSA -keysize 3072 -validity 10000 \
    -dname 'CN=Personal Android Release' -storetype PKCS12 -keystore "$keys/release.p12" \
    -storepass:file "$keys/signing.pass" -keypass:file "$keys/signing.pass"
)
```

Protect both files and back them up together in an encrypted vault. Anyone who has both can sign an update. Losing them prevents in-place upgrades. Run the next commands in the repository directory with one authorized Android device connected.

```sh
bash build-personal.sh
adb install -r app/build/outputs/apk/personal/SmsForwarder-Bark-arm64.apk
```

Use the same identity for later builds. This branch removes the in-app upstream updater. Obtainium entries for the upstream package are independent.

## Pairing

The first install starts with an empty app sandbox. Create a Bark channel with an HTTPS device URL and a new shared key on both endpoints. New channels default to AES256/GCM/NoPadding. Set the recipient to AES256, GCM and no padding. Use 32 random ASCII characters and leave the IV blank. Send one synthetic channel test before enabling any live rules. Keep the old sender disabled to avoid duplicate delivery.

The release disables app diagnostic logging through the local Log wrapper, analytics initialization and Android cloud backup. The app still stores channel configuration and forwarding history in its own local database. WorkManager may also persist queued messages. Treat app data and manual exports as sensitive. Other sender types have separate transport settings.
