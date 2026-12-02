# MyAppVPN: аудит и план отказоустойчивого выбора

Дата среза: 2026-12-02. Это аудит текущего Kotlin/Android-клиента и направлений, проверенных в исходниках ZedSecure, RawlineMobile и v2whitelist. Цель — сохранять Xray/TUN-архитектуру MyAppVPN и переносить только полезные решения, а не заменять клиент чужим core.

## Краткая сравнительная таблица

| Источник | Полезное для MyAppVPN | Применение | Не переносить |
|---|---|---|---|
| **MyAppVPN (текущая база)** | Android `VpnService`, TUN + tun2socks, Xray config/API pinning, app-path проверки, watchdog, per-network `ServerHealthLedger`, сетевой handover | Сохранить как основу. Дополнить probes, cooldown и безопасным failover в существующих границах | Не переписывать существующий service/core |
| **ZedSecure** | Разделение профиля автоселектора, политики выбора и конфигурации; пригодные идеи адаптивного выбора | Использовать как архитектурный ориентир для изолированных Kotlin policy и тестирования | Не переносить shared/desktop core или заменять Xray-конфигурацию |
| **RawlineMobile** | Разделение candidate plan и runtime-состояния, ограничение и повторное использование проверок | Применять при последующей декомпозиции selector/runtime, сохраняя текущий Xray balancer | Не переносить selector целиком и не создавать параллельный сетевой runtime |
| **v2whitelist / ПроБел** | Подозрение на traffic stall, подтверждение отдельным запросом, арбитраж по физической сети и отмена при offline | Адаптировать на Kotlin как сигналы watchdog; проверять физическую сеть отдельно от VPN-пути | Не добавлять Go/C++/v2w-core в клиент |

Все три репозитория принадлежат владельцу проекта; ограничение здесь архитектурное и операционное, не связанное с правами копирования.

## Карта подключения MyAppVPN

```text
Выбор режима/профиля
  -> MyVpnService строит Xray config и TUN
  -> Xray + tun2socks обслуживают VPN-путь приложений
  -> для Auto: configRepository строит ограниченный balancer pool
  -> Xray API pin (`bo`) выбирает proxy-N без перезапуска TUN/Xray
  -> app-path проверяет фактический путь DNS/TLS приложений
  -> watchdog подтверждает деградацию, отдельно проверяет физический интернет
  -> свежий per-network reserve или ограниченный side-search
  -> pin нового кандидата и повторная app-path проверка
  -> если pool исчерпан: ограниченная эскалация/backoff, без бесконечного цикла
```

Сетевой callback наблюдает физический default network. Handover обрывает/отменяет проверки старого маршрута, перезапускает Xray на новом underlying network, сбрасывает per-network search state и начинает проверку заново. TUN/tun2socks по возможности остаются поднятыми.

## Изменения отказоустойчивости в текущей ветке

- Room v8 хранит per-network probe timing, mean latency, jitter, first-data latency, counters и EMA failure rate. Миграция v7→v8 добавочная; SQL-последовательность проверена исполнением на SQLite, включая порядок колонок и составной ключ.
- Ledger ранжирует свежие успешные micro-probes по latency/jitter/failure rate, фильтрует более поздние ошибки и cooldown. События записываются wall-clock timestamps; монотонное время остаётся для handover-интервалов.
- `MicroTestResult` различает допустимые server/path verdicts от harness/endpoint ошибок. Неизвестные исключения и HTTP-отказы probe endpoint не объявляются отказом сервера; логи используют whitelisted-коды.
- Боковые поиски, background reserve scan и batch tests используют общий semaphore. Жёсткий максимум — 4 Xray-процесса, на low/mid memory class лимит уменьшается до 2/3.
- Auto строит ограниченный scan из максимум 12 кандидатов, исключая текущий pin, cooldown и уже свежие per-network успехи. Подтверждённый Auto route запускает пополнение кэша; глобальная `VERIFIED`-метка сама по себе не считается проверкой на другой сети.
- Probe результаты, пересекающие handover, не записываются. Если физическая сеть offline, failover откладывается без исчерпания пула; inconclusive harness-результаты тоже не расходуют server tried-set.
- Traffic stall — только подозрение по sustained upload/near-zero download. Он запускает express tunnel check, после чего обычная деградация подтверждается отдельно; один stall-сигнал сам по себе не обвиняет сервер.

## Режимы: смысл и границы

| Поведение | Реализация/семантика |
|---|---|
| **FAST** | При подтверждённом отказе сначала используется свежий per-network reserve, затем ограниченный search. Pin делается через доступный Xray API без намеренного перезапуска TUN. Каждый новый pin всё равно проходит app-path confirmation. |
| **SMART** | Pool ранжируется по app-path history, свежим micro-probes, cooldown и качеству probes; физическая сеть и harness-ошибки отделены от server verdict. Текущий pin остаётся sticky, пока деградация не подтверждена. |
| **SEAMLESS** | Xray API hot-pin может переключить outbound без перезапуска TUN/Xray. Это описание механизма, **не гарантия сохранения TCP-сессий**: существующие flow могут оборваться при смене outbound. |

В приложении сейчас нет отдельной пользовательской настройки с тремя независимыми профилями `SEAMLESS/SMART/FAST`; это целевая семантика поведения существующего Auto. Существующая sticky-политика избегает проактивного churn: отдельное числовое latency Switch Margin не введено, поскольку клиент не выполняет плановое переключение между двумя здоровыми маршрутами. Если такой режим потребуется, его следует добавить отдельно на измеримых score текущего и кандидата, с порогом и тестами против ping-pong.

## Ограничения текущего среза

- Новые unit-тесты покрывают DAO/ledger ordering, cooldown, migration SQL, quality ranking, probe verdict, concurrency, reserve cap и stall/physical policy. Они добавлены, но не запускались в этой среде.
- Полная Room processor/schema validation и Android build остаются за пользовательской сборкой APK; SQLite-проверка выше не заменяет Room validation.
- Переключение не обещает сохранить TCP-сессии. Это следует проверять отдельно на реальных Android сетях и Xray API версии проекта.
- До включения любого будущего proactive Switch Margin нужны полевые latency samples и измерение стоимости проб/трафика; пока приоритет — не переключаться без подтверждённой деградации.
