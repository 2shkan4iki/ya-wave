# ya-wave

## Сборка iOS `.ipa` через GitHub Actions

В репозитории настроен workflow [`.github/workflows/build-ios-ipa.yml`](.github/workflows/build-ios-ipa.yml), который собирает неподписанный `ya-wave-*-ios-unsigned.ipa` (`arm64`, iOS 16+) на раннере `macos-latest` без платного Apple Developer аккаунта.

### Способ 1: Ручной запуск
1. Откройте вкладку **Actions → Build iOS IPA** на GitHub.
2. Нажмите **Run workflow**, выберите нужную ветку, конфигурацию (`Release` / `Debug`) и при необходимости укажите версию.
3. После завершения сборки скачайте `.ipa` из секции **Artifacts**.

### Способ 2: Автоматический релиз по тегу
```bash
git tag v1.0.0
git push origin v1.0.0
```
Workflow соберёт `.ipa`, загрузит его в Artifacts и прикрепит к GitHub Release `v1.0.0`.

### Установка `.ipa` на iPhone / iPad (iOS 16+)
Установите скачанный `ya-wave-*-ios-unsigned.ipa` через **Sideloadly**, **AltStore**, **SideStore** или **TrollStore**.
