<p align="center">
  <img src="assets/branding/yawave-social-preview.png" alt="YaWave" width="100%">
</p>

# YaWave

[English](README.md) | **Русский** | [Telegram](https://t.me/YaWaveApp)

Неофициальный кроссплатформенный клиент Яндекс Музыки на Kotlin Multiplatform и Compose Multiplatform. Один общий код для Android, iOS и десктопа (Linux, Windows, macOS).

## Возможности

- Вход в аккаунт, главная, поиск, чарты, коллекция, история, «Моя волна»
- Страницы артистов, альбомов и плейлистов, «Мои артисты», дизлайки
- Плеер с эквалайзером, DJ-кроссовером и визуализацией баса
- Офлайн-режим: скачивание треков и воспроизведение без сети
- Локализация интерфейса, онбординг
- Встроенная проверка и загрузка обновлений

### Окно и системный трей на компьютере

В Windows кнопки сворачивания, разворачивания, восстановления и закрытия окна встроены в интерфейс YaWave. Перетащите окно за верхнюю часть или дважды щёлкните по ней, чтобы развернуть окно или вернуть ему прежний размер.

По умолчанию при закрытии окна YaWave сворачивается в трей, а музыка продолжает играть. Щёлкните по значку в трее, чтобы показать окно. В меню значка можно запустить, приостановить или остановить воспроизведение, перейти к предыдущему или следующему треку, поставить лайк или дизлайк. Там же есть команды **«Показать окно»** и **«Выйти»**.

Чтобы при закрытии окна приложение завершало работу, отключите **«Настройки → Система → Работать в фоне»**. Если системный трей недоступен, закрытие окна также завершает работу YaWave.

В Linux с Hyprland и Waybar добавьте `"tray"` в список `modules-right` в конфигурации Waybar и перезагрузите панель. Значок появится автоматически, даже если Waybar запустится позже YaWave. Если трей исчезнет, пока окно YaWave скрыто, оно снова откроется.

## Стек

- Kotlin 2.4, Compose Multiplatform 1.13
- Ktor (HTTP и WebSocket), kotlinx.serialization, kotlinx.coroutines
- Coil 3 для изображений
- Gradle (Kotlin DSL), AGP 9

## Структура

| Путь | Назначение |
| --- | --- |
| `shared/` | Общий код: сеть, аудио, авторизация, UI, обновления |
| `androidApp/` | Android-приложение (minSdk 26) |
| `iosApp/` | iOS-приложение (Xcode) и виджет загрузок |
| `desktopApp/` | Десктопное приложение (JVM) |
| `packaging/` | Сборка AppImage, пакета Arch, установщика Windows (Inno Setup) |
| `assets/branding/` | Логотипы и баннеры |
| `tools/` | Скрипты генерации темы и палитры |

## Сборка и запуск

Требуется JDK 17+ (toolchain подтягивается автоматически). Для Android — Android SDK, для iOS — macOS и Xcode.

```bash
# Десктоп
./gradlew :desktopApp:run

# Android (debug APK)
./gradlew :androidApp:assembleDebug

# Тесты общего модуля
./gradlew :shared:jvmTest
```

iOS: откройте `iosApp/iosApp.xcodeproj` в Xcode и запустите проект.

### Пакеты для десктопа

```bash
./gradlew :desktopApp:packageReleaseDeb  # Debian/Ubuntu
./gradlew :desktopApp:packageReleaseRpm  # Fedora/openSUSE
./gradlew :desktopApp:packageReleaseDmg  # macOS

# AppImage и пакеты Arch Linux
./gradlew :desktopApp:createReleaseDistributable
DIST_DIR="desktopApp/build/compose/binaries/main-release/app/YaWave"
VERSION="$(sed -n 's/^app\.version=//p' gradle.properties)"
./packaging/linux/build-appimage.sh "$DIST_DIR" "$VERSION" dist/linux
./packaging/linux/build-arch-pkg.sh "$DIST_DIR" "$VERSION" dist/linux
```

Из release-пакетов удаляется неиспользуемый JVM-код. В Linux установите `binutils`, чтобы также удалить неиспользуемые нативные символы. Результаты находятся в `desktopApp/build/compose/binaries/main-release/`.

В Windows x64 выполните `gradlew.bat :desktopApp:createReleaseDistributable` и соберите `packaging/windows/yawave.iss` через Inno Setup. Gradle проверит и упакует FFmpeg для воспроизведения музыки и клипов. Пользователям не нужно отдельно устанавливать mpv или FFmpeg. Во время воспроизведения YaWave появляется в микшере громкости Windows.

## Сообщество

Новости, обновления и обсуждение: [Telegram](https://t.me/YaWaveApp).

## Дисклеймер

Проект не связан с Яндексом и не одобрен им. Используйте на свой риск и в соответствии с условиями сервиса.

## Лицензия

YaWave распространяется по лицензии [MIT](LICENSE). В установщик для Windows входит отдельный исполняемый файл FFmpeg под лицензией [GPLv3](packaging/windows/ffmpeg/COPYING.GPLv3). Сведения о сборке и ссылки на исходный код есть в [описании FFmpeg](packaging/windows/ffmpeg/NOTICE.txt).
