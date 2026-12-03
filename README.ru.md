# MyVpn

Лёгкий Android VPN-клиент на Kotlin с Xray. Сейчас проект в разработке: сохраняем рабочее VPN-ядро и поэтапно упрощаем приложение под личное тестирование.

## Планируемые возможности

- Один ARM64 APK для современных 64-битных Android-устройств.
- Автоматический выбор рабочего сервера и failover без выключения системного VPN-туннеля, если это позволяет состояние сети.
- Одна встроенная ссылка на список серверов, кэш последней успешной загрузки и ручное обновление.
- Полностью офлайн-проверка ключа активации.
- Русский минималистичный интерфейс.

## Сборка Android

Требуются JDK 17, Android SDK, Android NDK `28.2.13676358` и CMake `3.22.1`.

```sh
./gradlew :app:assembleRelease :keygen:assembleRelease
```

Собираются два отдельных приложения: MyVpn (`tkm.vitamin.vpn`) и административный MyVpn KeyGen (`tkm.vitamin.keygen`).

Текущая тестовая release-сборка настроена без R8 и подписывается debug-ключом. Это только для личной проверки, не для публикации. Для публичного релиза нужен отдельный release-keystore, который нельзя добавлять в Git.

Workflow находится в `.github/workflows/android-apk.yml` и запускается вручную (`workflow_dispatch`), не на каждый push.

## Конфигурация

- Отображаемое название: `app/src/main/res/values/strings.xml`.
- Package/Application ID: `tkm.vitamin.vpn` в `app/build.gradle.kts`.
- URL списка серверов, публичный ключ-заглушка и контакты: `app/src/main/java/com/myappvpn/config/AppConfig.kt`.

## Уведомления о лицензиях

Не удаляйте обязательные copyright-, license- и third-party notices. Они сохранены в `LICENSE` и сопровождающих файлах компонентов.
