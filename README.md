<p align="center"><img src="docs/icon.png" width="128" alt="AutoBridge"></p>

# AutoBridge

AutoBridge is an Android app that shows its own car desktop (music, navigation, phone apps) on head units that only support Baidu CarLife 2.0 over USB. Android Auto is not used. It needs Android 13 or newer and a one-time activation. It is a fork of [Headswap](https://github.com/YegorkaPomidorka/headswap) by Yegor (yegorkapomidorka) and contributors, rebranded with a new name, icon and package id (`com.autobridge.app`) so it installs side by side with Headswap. Unofficial, not affiliated with Google or Baidu. GPL-3.0.

The app UI is available in English and Arabic.

## Upstream

- Original project: https://github.com/YegorkaPomidorka/headswap. Its full documentation (how it works, supported cars) is copied in [docs/UPSTREAM_README.md](docs/UPSTREAM_README.md).
- The GPL-3.0 license stays as is ([LICENSE](LICENSE)); the original authors are credited on the About screen.

## Build

```
cd android
./gradlew assembleDebug
```

- Requires the Android SDK (compileSdk 37) and JDK 17+.
- No Android Auto certificates are needed: the Android Auto protocol stack has been removed.
- Release signing: the key comes from GitHub Secrets in CI; locally `~/.android-keys/autobridge-release.properties`.

## Updates

The app checks https://github.com/hp8crn9vmd-code/AutoBridge/releases (tag `vX.Y.Z`, file `autobridge-X.Y.Z.apk`) and updates itself. The CarLife head-unit emulator for a tablet is released separately as `emulator-vX.Y.Z`.
