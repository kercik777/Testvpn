# Перенос VPN-архитектуры RawlineMobile в MyAppVPN

Документ фиксирует результаты Этапов 1–3 задания на полную замену VPN-движка:
аудит обоих проектов, карту компонентов и план интеграции.
Этапы 4–6 выполняются по этому плану последовательными коммитами в ветке
`arena/97a0700c-testvpn`. Статус: Этапы 1–3 завершены. Фаза 4.1 выполнена
(корень репозитория = дерево RawlineMobile `db81ce1b`, `rawline-mobile/` удалён после
переноса; `PACKAGE_NAME=tkm.vitamin.vpn`; `:keygen` подключён с явными версиями плагинов
под AGP 8.8.1/Kotlin 2.0.21; старый workflow `android-apk.yml` удалён, `unit-tests.yml`
переписан под Rawline: сборка RawlineCore + `:app:testOssDebugUnitTest`).
Исходники нашей оболочки MyAppVPN сохранены в истории ветки (коммит `fac7787`,
`app/src/main/java/com/myappvpn/**`) и возвращаются в Фазе 4.2.

Источники фактов: локальный аудит `/home/user/Testvpn` (коммит `fac7787`) и клон
`https://github.com/ttrroyy/RawlineMobile` (коммит `db81ce1b95895baf7e4dd8a8da678ff481de6a4d`,
2026-12-03). Лицензии обоих проектов — GPL-3.0, конфликтования лицензий нет.

---

## Этап 1. Аудит

### 1.1. Наш проект (MyAppVPN, текущее состояние)

| Аспект | Факт |
|---|---|
| Стек UI | Jetpack Compose + Material3, Hilt, Navigation Compose, один `MainActivity` |
| Размер | 202 Kotlin-файла, ~39 700 строк |
| applicationId | `tkm.vitamin.vpn`, namespace `com.myappvpn`, versionName 2.4.0 (versionCode 20) |
| Gradle | Gradle 9.3.1, AGP 9.1.0, Kotlin 2.2.10, KSP 2.2.10-2.0.2, compileSdk 36, minSdk 26, targetSdk 34 |
| VPN-движок (под замену) | Собственный: `service/MyVpnService.kt` (VpnService+TUN), предсобранные `app/src/main/jniLibs/arm64-v8a/libcore.so` (Xray) и `libnetstack.so` (tun2socks), CMake в `app/src/main/cpp`, модуль `tun2socks-owner/` |
| Проверка/автовыбор (под замену) | `domain/validation/*` (AppPathProbe, XrayMicroTest, RouteVerification), `service/*Policy.kt`, `ConnectionController`, watchdog, фоновый скан — вся логика прошлого цикла работ |
| Подписки (под замену) | `data/parser`, `data/repository`, `data/remote`, `FetchServersUseCase`, URL в `config/AppConfig.kt` (`SUBSCRIPTION_URL_POZOR`, gist) |
| Оболочка (сохраняется) | `ui/screens/*` (Home, Servers, Settings, Stats, SplitTunnel, Dns, Hotspot, Offers, Project, Activation), `ui/theme`, `ui/navigation`, `ui/components` |
| Активация (сохраняется) | `security/ActivationManager.kt` — офлайн ECDSA-ключи, привязка к устройству (androidId), зашифрованная запись (Android Keystore AES-GCM), контроль времени; `ui/screens/ActivationScreen.kt`; модуль `:keygen` (генератор ключей, отдельное приложение) |
| CI | `.github/workflows/unit-tests.yml` (JVM-тесты, без APK), `.github/workflows/android-apk.yml` (assembleRelease app+keygen) |
| Проверка локально | В песочнице нет JDK и Go: локальная сборка невозможна, верификация только через CI |

### 1.2. RawlineMobile (источник переноса)

| Аспект | Факт |
|---|---|
| Происхождение | Форк ThroneForAndroid (линия NekoBoxForAndroid / SagerNet), существенно доработанный |
| Стек UI | Классические View: Activities/Fragments, RecyclerView, Material Components, ViewBinding. **Compose нет** |
| Размер | 680 Kotlin-файлов, ~126 800 строк; 140 файлов unit-тестов (`app/src/test`) |
| Пакеты | Файлы лежат в `io/nekohasekai/sagernet/*` и `moe/matsuri/nb4a/*`, но package-объявления — `app.rawline.mobile.*`; namespace `app.rawline.mobile` |
| applicationId | `app.rawline.mobile` (из `nb4a.properties`: PACKAGE_NAME), VERSION_NAME 1.1.9, VERSION_CODE 115 |
| Gradle | Gradle 8.10.2, AGP 8.8.1, Kotlin 2.0.21, KSP 2.0.21-1.0.27, compileSdk/targetSdk 35, minSdk 24, buildTools 35.0.1 |
| Ядро | **RawlineCore.aar** (gomobile, пакет `app.rawline.core.mobile.Mobile`, `go.Seq`): sing-box + Xray в одном Go-ядре. Собирается из исходников `github.com/ttrroyy/Rawline` по закреплённому коммиту (`THRONE_AAR_REF=407a68a5…`, `THRONE_CORE_REF=e5c3c405…` в `nb4a.properties`) действием `.github/actions/rawline-core` (Go 1.27 + NDK + патчи из `core-patches/` и `scripts/patch_mobile_*.py`, `scripts/prepare_mobile_core.py`). Готовый AAR из Releases **не скачивается** — собирается |
| Нативные транспорты (carriers) | Отдельные бинарники протоколов (MRTT, olcRTC, OpenFlux, CSQTT, DNS-туннели и др.) собираются действием `carriers.yml` из закреплённых коммитов оригинальных репозиториев; `scripts/stage_native_transports.py` скачивает готовые архивы из **Releases ttrroyy/RawlineMobile** и сверяет SHA-256 из `native-transports.lock.json`. Лицензии клиентов — `app/src/main/assets/carrier-licenses` (генерируются при сборке) |
| Процессная модель | Ядро живёт в отдельном процессе `:bg`; UI общается через AIDL: `ISagerNetService` (состояние VPN, urlTest, auto-selector, live-stats), `ICoreService` (тесты, подписки, WARP, диагностика) |
| Ключевые подсистемы движка | `bg/` (VpnService/TUN, BaseService, CoreService, CoreRuntime, ProxyService), `bg/proto/` (BoxInstance, CoreConfig — генерация конфигов sing-box/Xray), `bg/test/` (TestEngine, UrlTestRunner, SpeedTestRunner — проверка задержки/скорости), `bg/autoselector/` (клиент к автоселектору **внутри Go-ядра**: `box.queryAutoSelectors()`, `autoSelectorAction`), `bg/carrier/` (запуск нативных транспортов), `database/` (Room: ProxyEntity/ProxyGroup/Route*, ProfileManager, GroupRepo, DataStore-настройки), `group/` (подписки: SubscriptionFetch/Queue/Scheduler/Reconcile, RequestIdentity — User-Agent), `outbound/` (парсеры всех протоколов и генерация outbound JSON), `validation/` |
| Подписки | Загрузка через OkHttp с `RequestIdentity`: User-Agent по умолчанию `Happ/3.0 + <app UA>`, опциональный HWID, настраиваемые заголовки/таймауты на группу; очередь обновлений, расписание (WorkManager), reconcile профилей, фильтры имён |
| Auto Selector | Алгоритм (пробы, ранжирование, cooldown, anti-flap, pin) реализован в Go-ядре Rawline (core/mobile/autoselector.go в репозитории ttrroyy/Rawline) + патч `core-patches/auto-selection-and-system-tun.patch`; Kotlin — рантайм-обёртка `bg/autoselector/*` и статус через AIDL |
| Настройки | `database/DataStore` (SharedPreferences-обёртка) + `SettingsRegistry`; ключи проверяются скриптами `scripts/check_settings_keys.py` |
| Сборка APK | `.github/workflows/ci.yml` + композитное действие `.github/actions/android-build`; ABI-сплиты armeabi-v7a/arm64-v8a/x86_64, flavor oss/fdroid |
| Лицензия | GPL-3.0; у сторонних клиентов свои лицензии рядом с бинарниками |

### 1.3. Ключевые несовместимости (найдены аудитом, не скрываются)

1. **UI-стеки разные.** Rawline — View/Activities; наша оболочка — Compose в одном Activity.
   Движок Rawline от UI отделён границей AIDL + `database`/`group` API, поэтому Compose-оболочка
   может работать поверх движка без переноса View-UI. View-UI Rawline на переходный период
   остаётся в проекте (не стартовый экран), удаляется отдельной фазой после паритета функций.
2. **Toolchain разный.** Наш: Gradle 9.3.1/AGP 9.1/Kotlin 2.2.10. Rawline: Gradle 8.10.2/AGP 8.8.1/Kotlin 2.0.21.
   Rawline-код чувствителен к версии Kotlin (в `app/build.gradle.kts` зафиксирован комментарий про
   editor 0.23.7 именно из-за Kotlin 2.2). **Базой становится toolchain Rawline**; наше
   (Gradle 9) не навязывается движку. Compose в Rawline-модуль добавляется плагином
   `org.jetbrains.kotlin.plugin.compose` 2.0.21 + Compose BOM, совместимым с Kotlin 2.0.21;
   Hilt — версии 2.51.x/2.52.x под KSP 2.0.21-1.0.27. Наши экраны используют Material3 и
   hilt-navigation-compose — обе зависимости доступны для этого стека, но экраны потребуют
   проверки API (Compose BOM новее/старее может дать мелкие несовместимости — правится в коде оболочки, не движка).
3. **applicationId.** У нас `tkm.vitamin.vpn`, у Rawline `app.rawline.mobile`. Сохраняем наш
   (`PACKAGE_NAME=tkm.vitamin.vpn` в `nb4a.properties`): пользователи и активация привязаны к нему.
   Namespace и пакеты кода остаются `app.rawline.mobile.*` — это внутренняя деталь, не видимая пользователю.
4. **Два Room/БД и два стора настроек.** Rawline: Room `SagerDatabase` + DataStore-preferences.
   Наша оболочка читала свои DataStore/Room. После переноса единственный источник правды по
   профилям/группам/настройкам VPN — Rawline (`ProfileManager`, `GroupRepo`, `DataStore`).
   Наши сущности серверов (`data/db`, `data/model`) удаляются; ViewModel-ы оболочки переписываются на Rawline API.
5. **minSdk.** Rawline 24, наш 26. Остаётся 24 (расширяет охват, движок на это рассчитан).
   compileSdk: Rawline 35 против нашего 36 — остаётся 35 (SDK 36 движком не проверен).
6. **Нативные carriers зависят от Releases автора.** `stage_native_transports.py` тянет архивы с
   `github.com/ttrroyy/RawlineMobile/releases`. По требованию независимости: архивы должны
   собираться нашим CI (`carriers.yml` + `scripts/build_carrier_clients.sh` и др. — все скрипты
   сборки в репозитории есть) и публиковаться в наш репозиторий/артефакты; `native-transports.lock.json`
   переезжает на наши URL с теми же SHA-256 (содержимое архивов детерминировано коммитами источников).
7. **Ядро строится из `github.com/ttrroyy/Rawline`.** Это исходная зависимость уровня sing-box/Xray
   (как любой upstream). Сборка идёт из закреплённого коммита с нашими копиями патчей —
   обязательного скачивания готовых бинарников нет. Для полной независимости следующий шаг —
   зеркало репозитория Rawline в нашу организацию (форк) и смена remote в действии сборки ядра;
   в плане это отдельный пункт, функционально ничего не меняющий.
8. **VK/MAX привязки, деплой серверов, OpenFlux и т.п.** — часть Rawline (UI-активити +
   движковые механизмы). Не вырезаются: требование — не терять функциональность Rawline.
   Наша старая реализация OpenFlux из MyAppVPN удаляется, остаётся Rawline-вариант.

---

## Этап 2. Карта компонентов

### 2.1. Остаётся от MyAppVPN (оболочка, не движок)

| Компонент | Путь | Что меняется при интеграции |
|---|---|---|
| Активация ключа | `security/ActivationManager.kt`, `ui/screens/ActivationScreen.kt`, `:keygen` | Ничего внутри. Гейт перед подключением сохраняется: нет активного ключа — VPN не стартует (проверка в точке запуска) |
| Дизайн/тема | `ui/theme/*`, `ui/components/*` | Перенос как есть в модуль Rawline; правки только при несовместимости версий Compose |
| Навигация | `ui/navigation/*` | Маршруты те же; меняются ViewModel-и за экранами |
| Экраны | `ui/screens/*` (Home, Servers, Settings, Stats, SplitTunnel, Dns, Hotspot, Offers, Project) | UI/вёрстка сохраняются; источники данных и действия переподключаются к Rawline API (см. 2.3). Экраны, дублирующие движковые функции Rawline, которых у нас нет (редакторы профилей и пр.), на первом этапе открывают соответствующие Rawline-активити |
| Тексты/брендинг | `res/values*` нашей оболочки | Имя приложения и строки — наши; у Rawline-ресурсов приоритетно не конфликтовать по именам (префиксы) |

### 2.2. Полностью заменяется (старый движок MyAppVPN удаляется)

| Компонент | Путь | Замена в Rawline |
|---|---|---|
| VpnService, TUN, tun2socks | `service/MyVpnService.kt`, `jniLibs/libcore.so`, `libnetstack.so`, `src/main/cpp`, `tun2socks-owner/` | `bg/VpnService.kt`, `bg/BaseService.kt`, TUN внутри RawlineCore (sing-box tun inbound) |
| Xray-интеграция | `domain/validation/XrayMicroTest.kt`, dynamic outbounds, pinning | RawlineCore (Xray внутри ядра) + `bg/proto/CoreConfig*` |
| Проверка серверов | `domain/validation/*` (AppPathProbe, RouteVerification), `TcpReachabilityProbe` | `bg/test/*` (TestEngine, URL/Speed тесты через ядро)
...[truncated 11005 chars]| Auto Select, переключение | `service/*Policy.kt`, `service/MyVpnService` watchdog | Ядерный автоселектор Rawline + `bg/autoselector/*` |
| Подписки и парсинг ссылок | `data/parser`, `data/repository`, `data/remote` | `outbound/*`, `group/*` (SubscriptionFetch/Queue/Reconcile, RequestIdentity UA) |
| Настройки VPN | наши DataStore-настройки | `database/DataStore`, `SettingsRegistry` |
| Фоновые работы | `worker/*`, фоновый скан | Rawline SubscriptionScheduler, автоселектор ядра |

### 2.3. Переносится из Rawline (движок целиком, без переписывания)

Весь модуль `app` RawlineMobile как основа: `bg/*` (сервисы, TUN, тесты, автоселектор-клиент,
carriers), `bg/proto/*` (генерация конфигов), `database/*` (Room, DataStore, ProfileManager,
GroupRepo), `group/*` (подписки), `outbound/*` (парсеры/генераторы всех протоколов),
`validation/*`, AIDL, ресурсы и View-UI (переходный период), `buildSrc`, `core-patches/`,
`carriers/`, `scripts/`, `.github/actions/*` (rawline-core, android-build, routeprofiles,
sing-box-dashboard). Ядро RawlineCore собирается из `ttrroyy/Rawline@407a68a5` нашим CI.

Точки сопряжения оболочки с движком (Фаза 4.3, реализовано в `com.myappvpn.rawline.RawlineBridge`):
состояние — `SagerConnection.Callback` + `DataStore.serviceState`; старт — контракт
`VpnRequestActivity.StartService()` (разрешение + `SagerNet.startService()`), стоп —
`SagerNet.stopService()`; профили/группы — `ProfileManager`/`GroupRepo` + их Listener-ы;
выбор — `DataStore.selectedProxy` (+ `SagerNet.reloadService()` при запущенном сервисе);
пинг — `TestSessionClient.startGroup/startProfiles(TestSpec.KIND_URL)`; подписки —
`CoreServiceClient.call { subscribeUrl / refreshGroup }`; автоселектор —
`AutoSelectorClient.status` + `ISagerNetService.autoSelectorRecheck/Select`.

---

## Этап 3. План интеграции (принятые решения)

1. **База — проект Rawline** (Gradle 8.10.2, AGP 8.8.1, Kotlin 2.0.21). Наш toolchain
   (Gradle 9/Kotlin 2.2) движку не навязывается.
2. **Оболочка — наши Compose-экраны** в том же модуле `app` (пакет `com.myappvpn.*`),
   Compose добавляется плагином 2.0.21 из buildSrc classpath; Hilt не вводится —
   зависимости оболочки конструируются вручную, аннотации Hilt из перенесённого кода сняты.
3. **applicationId сохраняется наш** (`PACKAGE_NAME=tkm.vitamin.vpn`); namespace и пакеты
   движка — `app.rawline.mobile.*`.
4. **Активация — единый гейт**: экранный (оболочка) + в точке запуска
   (`SagerNet.startService()` проверяет `ActivationGate`); истёк ключ при подключённом
   VPN — оболочка останавливает сервис.
5. **Независимость**: RawlineCore собирается из закреплённого коммита; carriers в Фазе 4.5
   переводятся на сборку нашим CI (до этого staging тянет архивы из Releases апстрима —
   зафиксировано как незакрытый пункт, а не скрыто).
6. **Лицензии**: GPL-3.0 обоих проектов; лицензии carriers генерируются в
   `assets/carrier-licenses` сборочными скриптами Rawline.

---

## Этап 4. Реализация (журнал фаз)

- **4.1. База.** ✔ Корень репозитория заменён деревом RawlineMobile `db81ce1b`;
  `:keygen` подключён (плагины из buildSrc classpath, Compose BOM 2024.12.01);
  CI `unit-tests.yml` переписан: сборка RawlineCore + `:app:testOssDebugUnitTest` —
  **560 тестов, 0 failures** (run 47285111787).
- **4.2. Оболочка.** ✔ В модуль Rawline добавлены Compose (плагин, BOM, material3,
  activity-compose), наши `ui/theme` (шрифт Inter, `R` → `app.rawline.mobile.R`),
  `security/ActivationManager` (без Hilt), `config/AppConfig`, `ActivationScreen`;
  наш `MainActivity` — единственный LAUNCHER (алиасы Rawline отключены).
  Критерий CI: компиляция + 560 тестов (run 47286307601).
- **4.3. Переподключение экранов.** ✔ `RawlineBridge`; Home (состояние, подключение/
  отключение, карточка автоселектора), Servers (группы/профили, выбор, пинг группы,
  прогресс теста, добавление и обновление подписок), вкладка «Ещё»; нижняя навигация.
  Редакторы профилей и расширенные настройки пока открывают UI Rawline (кнопка
  «Полное управление (Rawline)») — это настоящий UI движка, не заглушка.
  Критерий CI: компиляция + 560 тестов (run 47287478068).
- **4.4. Идентичность и доступ.** ✔ `PACKAGE_NAME=tkm.vitamin.vpn`; имя приложения
  MyAppVPN; гейт активации в `SagerNet.startService()`; останов VPN при истечении ключа;
  старые URL подписок MyAppVPN удалены из `AppConfig`. Старых классов движка в дереве
  не осталось (проверка: `app/src/main/java/com/myappvpn` содержит только config,
  rawline, security, ui).
- **4.5. Независимая сборка.** ◐ Добавлен ручной workflow `.github/workflows/android-apk.yml`
  (android-build действие Rawline: ядро из исходников, carriers, `assembleOssDebug`,
  проверка `.so` в APK, артефакт). **Не закрыто:** `stage_native_transports.py` всё ещё
  скачивает готовые архивы carriers из Releases `ttrroyy/RawlineMobile`; перевод на
  собственную сборку (`carriers.yml` апстрима + публикация в наши Releases с теми же
  SHA-256 из `native-transports.lock.json`) — отдельная задача, как и зеркало
  репозитория `ttrroyy/Rawline`.
- **4.6. Проверка APK.** ✔ Прогон `android-apk.yml` 47288807998: BUILD SUCCESSFUL,
  в `RawlineMobile-1.1.9-arm64-v8a-debug.apk` присутствуют `lib/arm64-v8a/librawline.so`
  (ядро RawlineCore), `libqwdtt.so`, `libfreeturn.so`, `libolcrtc.so` — всего 20 `.so`;
  артефакт `myappvpn-rawline-apk-21` (4 APK: 3 ABI-сплита + universal). Проверка работы
  на устройстве POCO X7 Pro — за владельцем.

## Этап 5. Проверка отсутствия старого движка

- `com.myappvpn.service`, `com.myappvpn.domain`, `com.myappvpn.data` — отсутствуют (удалены в 4.1).
- `libcore.so`/`libnetstack.so`/`tun2socks-owner` — удалены; нативные библиотеки в APK —
  только RawlineCore и carriers Rawline.
- Единственный VPN в манифесте — сервисы Rawline (`bg/VpnService`, `bg/ProxyService`, `CoreService`).

## Этап 6. Самостоятельный APK

Ручной запуск: GitHub → Actions → **Android APK (manual)** → Run workflow
(`app:assembleOssDebug`) → APK в артефактах прогона (`myappvpn-rawline-apk-*`),
debug-подпись, ставится сразу. Локально (при наличии JDK 17, Android SDK 35, Go 1.27, NDK 28):
`python3 scripts/stage_native_transports.py`, собрать RawlineCore действием
`.github/actions/rawline-core` (или вручную по его шагам), затем `./gradlew app:assembleOssDebug`.

## Честные ограничения

- В песочнице нет JDK/Go: вся верификация — CI (юнит-тесты и компиляция). Поведение на
  реальном устройстве не заявляется до проверки на POCO X7 Pro.
- View-UI Rawline остаётся в проекте (не стартовый): удаляется после паритета функций
  оболочки (редакторы профилей, маршруты, деплой, VK/MAX).
- Статистика трафика/скорости на Home оболочки и экран настроек на `DataStore` — следующие
  инкременты Фазы 4.3; сейчас эти функции доступны в UI Rawline.

## Корректировка курса (решение владельца)

По решению владельца оболочка MyAppVPN (Compose-экраны, тема, собственный MainActivity)
**полностью удалена**: приложением является сам Rawline с его интерфейсом и дизайном.
Причина двух иконок после установки найдена: лаунчер-алиас Rawline остался включённым
рядом с лаунчером оболочки — теперь единственный лаунчер — Rawline.

Что осталось от MyAppVPN внутри проекта (не интерфейс): система активации —
`com.myappvpn.security.ActivationManager/ActivationGate` и `config/AppConfig`
(публичный ключ). Активация встроена в UI Rawline (`ui/ActivationPrompt` при старте
`MainActivity`), гейт в `SagerNet.startService()` сохранён. Модуль `:keygen`
(генератор ключей администратора) сохранён и по-прежнему попадает в артефакт сборки.
Фазы 4.2/4.3 (оболочка, RawlineBridge, Home/Servers) отменены этим решением и
удалены из дерева; фазы 4.1, 4.4 (идентичность/гейт), 4.5, 4.6 действуют.
