<p>
  <img src="docs/readme-cover.svg" width="100%" alt="TG WS Proxy for Android — Kotlin interface, Go core">
</p>

**Локальный прокси для Telegram на Android.** Приложение помогает при замедлении и блокировках Telegram: передаёт трафик через WebSocket и работает в фоне. Интерфейс написан на Kotlin, сетевое ядро — на Go.

**[Скачать APK →](https://github.com/keelbismark/tg-ws-proxy-android/releases/latest)** &nbsp; [Сборка](CONTRIBUTING.md) · [Сообщить о проблеме](https://github.com/keelbismark/tg-ws-proxy-android/issues) · [MIT](LICENSE)

Android 7.0+ · arm64-v8a / armeabi-v7a / x86_64 · [Проверки CI](https://github.com/keelbismark/tg-ws-proxy-android/actions/workflows/ci.yml)

## Подключение в два нажатия

1. Скачайте актуальный **`tg-ws-proxy-v*.apk`** из [релизов](https://github.com/keelbismark/tg-ws-proxy-android/releases/latest) и установите на телефон.
2. Запустите приложение и нажмите **«Запустить прокси»**.
3. Нажмите **«Подключить в Telegram»** и подтвердите добавление локального прокси.

Для следующего запуска можно вынести переключатель в шторку быстрых настроек Android.

## На экране

<p>
  <img src="docs/screenshots/screen_running.png" width="260" alt="Работающий прокси: подключение в Telegram, параметры и диагностика шлюзов">
  <img src="docs/screenshots/screen_settings.png" width="260" alt="Настройки приложения: локальный порт, SNI и резервное подключение">
</p>

Подключение и диагностика доступны на главном экране. Порт и параметры соединения — в настройках.

## Что есть в приложении

- **Контроль соединения.** Скорость, активные сессии и состояние прокси на главном экране.
- **Диагностика.** Проверка доступности и задержки до дата-центров и резервного шлюза.
- **Работа в фоне.** Сервис, автозапуск после перезагрузки и плитка быстрых настроек.
- **Параметры под свою сеть.** Локальный порт, SNI и резервное подключение через Cloudflare.
- **Восстановление состояния.** Сохранение настроек и их загрузка после рестарта сервиса.

<details>
<summary>Все возможности и технические подробности</summary>

* **Подключение:** Запуск сервиса и автоматический импорт настроек в Telegram в два нажатия.
* **Нативный интерфейс:** Тёмная тема в палитре Telegram Android, встроенный мониторинг сессий и скорости в реальном времени.
* **Диагностика шлюзов и дата-центров (DC Ping):** Встроенный тест доступности и измерение задержки (RTT) до основных дата-центров Telegram (DC2 Европа/РФ, DC4 медиа, DC1 США, DC5 Азия) и шлюза Cloudflare с наглядной цветовой индикацией.
* **Динамический пул зеркал Cloudflare:** Автоматическое фоновое (раз в 24 часа) и ручное обновление актуальных резервных зеркал из репозитория Flowseal с декодированием на лету.
* **Автозапуск при перезагрузке:** Возможность автоматического запуска прокси-сервиса при включении устройства (`BOOT_COMPLETED`).
* **Параметры соединения:**
  * Пресеты SNI-маскировки: Google, Apple, Cloudflare, Microsoft, Яндекс.
  * Автоматическая генерация валидных Fake TLS ключей (`ee<32 hex><domain in hex>`).
  * Настройка локального порта и переключение Cloudflare Fallback.
* **Безопасность и надёжность:**
  * Валидация цепочки TLS-сертификатов при обращении к внешним шлюзам (защита от MITM).
  * Строгий контроль размеров WebSocket-кадров для защиты от переполнения памяти (OOM).
  * Корректный graceful close сессий с ограниченным таймаутом.
* **Ресурсы:**
  * Оперативная память: ~10–14 МБ RAM.
  * Минимальная нагрузка на батарею благодаря горутинам Go.
* **Фоновый режим:**
  * Foreground Service с типами `specialUse`, `WakeLock` и `WifiLock`.
  * Плитка в шторке быстрых настроек Android (Quick Settings Tile).
  * Встроенные Keep-Alive пинги (30 сек) для предотвращения разрыва сессий.
  * Локальный DNS-кэш и параллельный опрос независимых DNS-серверов.
  * Автоматическое восстановление состояния и сохранённых настроек при рестарте сервиса ОС.

</details>

## Устройство проекта

Основано на [Flowseal/tg-ws-proxy](https://github.com/Flowseal/tg-ws-proxy). Ядро на Go поставляется как разделяемая библиотека `libtgproxy.so`; приложение на Kotlin и Material 3 управляет им через фоновый сервис.

<details>
<summary>Протокол и маршрут трафика</summary>

## Принцип работы

```
Telegram Client (на устройстве)
      │
      ▼ (MTProto TCP handshake с Fake TLS)
Локальный прокси: 127.0.0.1:1443 (Go Core в Foreground Service)
      │
      ├─► Валидация Fake TLS HMAC (маскировка под google.com, apple.com и др.)
      ├─► Извлечение DC ID (DC1..DC5) и типа сессии (media / non-media)
      ├─► Инкапсуляция пакетов в WebSocket over TLS (WSS)
      │
      ▼ (WSS по порту 443)
Telegram Web Gateways (kws*.noskomnadzor.co.uk / web.telegram.org)
      │ (при блокировке прямого WS — автоматический Fallback через Cloudflare)
      ▼
Telegram Data Centers (DC 1..5)
```

Маскировка выполняется локально: для интернет-провайдера и ТСПУ трафик выглядит как стандартное HTTPS/TLS-обращение к доверенному домену (Google, Apple iCloud и др.).

</details>

<details>
<summary>Сборка APK и нативного ядра</summary>

## Сборка

### Android APK

Требуется Android SDK и JDK 21+:

```bash
cd android
./gradlew assembleRelease
```

Собранный файл:
`android/app/build/outputs/apk/release/tg-ws-proxy-v1.1.0.apk`

### Нативное ядро (Go)

Кросс-компиляция библиотеки под Android выполняется через Android NDK Toolchain:

```bash
cd core

# arm64-v8a
$env:CGO_ENABLED="1"; $env:GOOS="android"; $env:GOARCH="arm64"; $env:CC="<NDK_PATH>/aarch64-linux-android35-clang"
go build -buildmode=c-shared -ldflags="-s -w" -o ../android/app/src/main/jniLibs/arm64-v8a/libtgproxy.so ./cmd/proxy

# armeabi-v7a
$env:CGO_ENABLED="1"; $env:GOOS="android"; $env:GOARCH="arm"; $env:GOARM="7"; $env:CC="<NDK_PATH>/armv7a-linux-androideabi35-clang"
go build -buildmode=c-shared -ldflags="-s -w" -o ../android/app/src/main/jniLibs/armeabi-v7a/libtgproxy.so ./cmd/proxy
```

</details>

---

[Руководство для разработчиков](CONTRIBUTING.md) · [Политика безопасности](SECURITY.md) · [Лицензия MIT](LICENSE)

Оригинальная идея и протокол: [Flowseal/tg-ws-proxy](https://github.com/Flowseal/tg-ws-proxy).

<sub>TG WS Proxy for Android · проект <a href="https://github.com/keelbismark">KeelBismarck</a></sub>
